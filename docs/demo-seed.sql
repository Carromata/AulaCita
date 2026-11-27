/* ============================================================
   AulaCita — Seed de demostración idempotente (SQL Server / Somee)
   Ejecutar en la base AulaCitaDB. Seguro de re-ejecutar.
   ============================================================ */
SET NOCOUNT ON;
SET XACT_ABORT ON;

DECLARE @Hoy date = CAST(GETDATE() AS date);
DECLARE @Lunes date = DATEADD(day, -(DATEPART(dw, @Hoy) + 5) % 7, @Hoy);
DECLARE @AdminId int = (
    SELECT TOP 1 u.IdUsuario FROM dbo.Usuario u
    JOIN dbo.Rol r ON r.IdRol = u.IdRol
    WHERE u.Activo = 1 AND r.Nombre IN (N'SuperAdministrador', N'Administrador')
    ORDER BY CASE r.Nombre WHEN N'SuperAdministrador' THEN 0 ELSE 1 END);

IF @AdminId IS NULL
BEGIN
    PRINT 'No hay usuario administrador activo. Abortando.';
    RETURN;
END

/* ---------- 0. Normalizar drift de esquema ---------- */
IF COL_LENGTH('dbo.DisponibilidadDocente', 'FechaInicioVigencia') IS NOT NULL
   OR COL_LENGTH('dbo.DisponibilidadDocente', 'FechaFinVigencia') IS NOT NULL
   OR COL_LENGTH('dbo.DisponibilidadDocente', 'DuracionCitaMinutos') IS NOT NULL
BEGIN
    DECLARE @drop NVARCHAR(MAX) = N'';
    SELECT @drop += N'ALTER TABLE dbo.DisponibilidadDocente DROP CONSTRAINT ' + QUOTENAME(name) + N';'
    FROM sys.check_constraints WHERE parent_object_id = OBJECT_ID('dbo.DisponibilidadDocente');
    EXEC sp_executesql @drop;
    IF COL_LENGTH('dbo.DisponibilidadDocente', 'FechaInicioVigencia') IS NOT NULL
        EXEC sp_rename 'dbo.DisponibilidadDocente.FechaInicioVigencia', 'VigenteDesde', 'COLUMN';
    IF COL_LENGTH('dbo.DisponibilidadDocente', 'FechaFinVigencia') IS NOT NULL
        EXEC sp_rename 'dbo.DisponibilidadDocente.FechaFinVigencia', 'VigenteHasta', 'COLUMN';
    IF COL_LENGTH('dbo.DisponibilidadDocente', 'DuracionCitaMinutos') IS NOT NULL
        EXEC sp_rename 'dbo.DisponibilidadDocente.DuracionCitaMinutos', 'DuracionMinutos', 'COLUMN';
    IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name='CK_Disponibilidad_Dia' AND parent_object_id=OBJECT_ID('dbo.DisponibilidadDocente'))
        ALTER TABLE dbo.DisponibilidadDocente ADD CONSTRAINT CK_Disponibilidad_Dia CHECK (DiaSemana BETWEEN 1 AND 7);
    IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name='CK_Disponibilidad_Horas' AND parent_object_id=OBJECT_ID('dbo.DisponibilidadDocente'))
        ALTER TABLE dbo.DisponibilidadDocente ADD CONSTRAINT CK_Disponibilidad_Horas CHECK (HoraInicio < HoraFin);
    IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name='CK_Disponibilidad_Vigencia' AND parent_object_id=OBJECT_ID('dbo.DisponibilidadDocente'))
        ALTER TABLE dbo.DisponibilidadDocente ADD CONSTRAINT CK_Disponibilidad_Vigencia CHECK (VigenteHasta IS NULL OR VigenteHasta >= VigenteDesde);
    IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name='CK_Disponibilidad_Duracion' AND parent_object_id=OBJECT_ID('dbo.DisponibilidadDocente'))
        ALTER TABLE dbo.DisponibilidadDocente ADD CONSTRAINT CK_Disponibilidad_Duracion CHECK (DuracionMinutos BETWEEN 5 AND 240);
END

IF COL_LENGTH('dbo.AsistenciaCita', 'AsistioApoderado') IS NOT NULL
   AND COL_LENGTH('dbo.AsistenciaCita', 'Asistio') IS NULL
    EXEC sp_rename 'dbo.AsistenciaCita.AsistioApoderado', 'Asistio', 'COLUMN';

/* ---------- 1. Asignar aulas a docentes sin aula ---------- */
;WITH t AS (
    SELECT IdDocente, ROW_NUMBER() OVER (ORDER BY IdDocente) AS rn
    FROM dbo.Docente WHERE Activo = 1 AND IdAula IS NULL),
a AS (
    SELECT IdAula, ROW_NUMBER() OVER (ORDER BY IdAula) AS rn
    FROM dbo.Aula WHERE Activo = 1 AND Tipo = N'AULA')
UPDATE d SET d.IdAula = a.IdAula
FROM dbo.Docente d
JOIN t ON t.IdDocente = d.IdDocente
JOIN a ON a.rn = ((t.rn - 1) % (SELECT COUNT(*) FROM a)) + 1;

/* ---------- 2. Disponibilidad 08:00-18:00 Lun-Vie ---------- */
DECLARE @Doc TABLE (IdDocente int);
INSERT INTO @Doc SELECT IdDocente FROM dbo.Docente WHERE Activo = 1;

DECLARE @d int, @dow int;
DECLARE cur CURSOR LOCAL FAST_FORWARD FOR SELECT IdDocente FROM @Doc;
OPEN cur; FETCH NEXT FROM cur INTO @d;
WHILE @@FETCH_STATUS = 0
BEGIN
    SET @dow = 1;
    WHILE @dow <= 5
    BEGIN
        IF NOT EXISTS (SELECT 1 FROM dbo.DisponibilidadDocente
                       WHERE IdDocente=@d AND DiaSemana=@dow AND Activo=1)
            INSERT INTO dbo.DisponibilidadDocente
                (IdDocente, DiaSemana, HoraInicio, HoraFin, VigenteDesde, VigenteHasta, DuracionMinutos, Activo)
            VALUES (@d, @dow, '08:00', '18:00', DATEADD(day,-60,@Hoy), NULL, 30, 1);
        IF NOT EXISTS (SELECT 1 FROM dbo.DisponibilidadDocente
                       WHERE IdDocente=@d AND DiaSemana=@dow AND Activo=1 AND HoraInicio <= '09:00')
            INSERT INTO dbo.DisponibilidadDocente
                (IdDocente, DiaSemana, HoraInicio, HoraFin, VigenteDesde, VigenteHasta, DuracionMinutos, Activo)
            VALUES (@d, @dow, '08:00', '13:00', DATEADD(day,-60,@Hoy), NULL, 30, 1);
        SET @dow += 1;
    END
    FETCH NEXT FROM cur INTO @d;
END
CLOSE cur; DEALLOCATE cur;

/* ---------- 3. Grados y secciones mínimos ---------- */
DECLARE @Grados TABLE (Nivel nvarchar(30), Grado nvarchar(20), Seccion nvarchar(10));
INSERT INTO @Grados VALUES
    (N'Primaria','1','A'),(N'Primaria','2','A'),(N'Primaria','3','A'),(N'Primaria','4','A'),
    (N'Primaria','5','A'),(N'Primaria','6','A'),(N'Secundaria','1','A'),(N'Secundaria','2','A'),
    (N'Secundaria','3','A'),(N'Secundaria','4','A'),(N'Secundaria','5','A');
INSERT INTO dbo.GradoSeccion (Nivel, Grado, Seccion, Activo)
SELECT g.Nivel, g.Grado, g.Seccion, 1 FROM @Grados g
WHERE NOT EXISTS (SELECT 1 FROM dbo.GradoSeccion x
                  WHERE x.Nivel=g.Nivel AND x.Grado=g.Grado AND x.Seccion=g.Seccion);

/* ---------- 4. Citas de la semana y del mes (solo si hay <5 esta semana) ---------- */
DECLARE @CitasSemana int = (SELECT COUNT(*) FROM dbo.Cita WHERE Fecha >= @Lunes AND Activo = 1);
IF @CitasSemana < 5
BEGIN
    DECLARE @Teachers TABLE (IdDocente int, rn int);
    INSERT INTO @Teachers
    SELECT IdDocente, ROW_NUMBER() OVER (ORDER BY IdDocente)
    FROM dbo.Docente WHERE Activo = 1;

    DECLARE @Relations TABLE (IdEstudianteApoderado int, rn int);
    INSERT INTO @Relations
    SELECT IdEstudianteApoderado, ROW_NUMBER() OVER (ORDER BY IdEstudianteApoderado)
    FROM dbo.EstudianteApoderado WHERE Activo = 1;

    DECLARE @Aulas TABLE (IdAula int, rn int);
    INSERT INTO @Aulas
    SELECT IdAula, ROW_NUMBER() OVER (ORDER BY IdAula)
    FROM dbo.Aula WHERE Activo = 1 AND Tipo = N'AULA';

    DECLARE @Motivos TABLE (Motivo nvarchar(500), rn int);
    INSERT INTO @Motivos VALUES
        (N'Seguimiento de rendimiento',1),(N'Apoyo en matemática',2),(N'Lectura comprensiva',3),
        (N'Inglés conversacional',4),(N'Orientación vocacional',5),(N'Reunión de avance',6),
        (N'Fortalecimiento de hábitos',7),(N'Preparación de examen',8),(N'Proyecto escolar',9),
        (N'Consejería personalizada',10);

    DECLARE @i int = 0, @Fecha date, @Hora time, @Estado nvarchar(20), @Modalidad nvarchar(20),
            @Motivo nvarchar(500), @TeacherId int, @RelationId int, @AulaId int, @EstadoId int, @CitaId int;

    -- Semana actual (Lun-Vie)
    DECLARE @Dia int = 0;
    WHILE @Dia < 5
    BEGIN
        SET @Fecha = DATEADD(day, @Dia, @Lunes);
        DECLARE @PorDia int = CASE WHEN @Fecha = @Hoy THEN 4 ELSE 3 END;
        DECLARE @k int = 0;
        WHILE @k < @PorDia
        BEGIN
            SET @Hora = TIMEFROMPARTS(8 + ((@i * 3 + @k) % 9), (@k % 2) * 30, 0);
            IF @Fecha < @Hoy SET @Estado = CASE WHEN @k = 0 THEN N'No asistió' ELSE N'Completada' END;
            ELSE IF @Fecha = @Hoy SET @Estado = CASE WHEN @k < 2 THEN N'Confirmada' ELSE N'Pendiente' END;
            ELSE SET @Estado = CASE WHEN @k = 0 THEN N'Pendiente' ELSE N'Confirmada' END;
            SET @Modalidad = CASE WHEN @i % 4 = 0 THEN N'VIRTUAL' ELSE N'PRESENCIAL' END;
            SET @TeacherId = (SELECT IdDocente FROM @Teachers WHERE rn = (@i % (SELECT COUNT(*) FROM @Teachers)) + 1);
            SET @RelationId = (SELECT IdEstudianteApoderado FROM @Relations WHERE rn = (@i % (SELECT COUNT(*) FROM @Relations)) + 1);
            SET @AulaId = (SELECT IdAula FROM @Aulas WHERE rn = (@i % (SELECT COUNT(*) FROM @Aulas)) + 1);
            SET @Motivo = (SELECT Motivo FROM @Motivos WHERE rn = (@i % 10) + 1);
            SET @EstadoId = (SELECT IdEstadoCita FROM dbo.EstadoCita WHERE Nombre = @Estado);

            INSERT INTO dbo.Cita
                (IdEstudianteApoderado, IdDocente, IdEstadoCita, Fecha, HoraInicio, HoraFin,
                 Modalidad, Motivo, RegistradoPorIdUsuario, IdAula, Activo)
            VALUES (@RelationId, @TeacherId, @EstadoId, @Fecha, @Hora, DATEADD(minute, 30, @Hora),
                    @Modalidad, @Motivo, @AdminId, @AulaId, 1);
            SET @CitaId = SCOPE_IDENTITY();
            INSERT INTO dbo.HistorialCita (IdCita, IdUsuario, Evento, EstadoAnterior, EstadoNuevo, Detalle)
            VALUES (@CitaId, @AdminId, N'ESTADO', NULL, @Estado, N'Datos de demostración');
            IF @Estado IN (N'Completada', N'No asistió')
                INSERT INTO dbo.AsistenciaCita (IdCita, Asistio, Observacion, RegistradoPorIdUsuario)
                VALUES (@CitaId, CASE WHEN @Estado = N'Completada' THEN 1 ELSE 0 END, N'Registro de demostración', @AdminId);
            SET @i += 1; SET @k += 1;
        END
        SET @Dia += 1;
    END

    -- Resto del mes para calendario/reportes
    DECLARE @FinMes date = EOMONTH(@Hoy);
    DECLARE @FechaMes date = DATEFROMPARTS(YEAR(@Hoy), MONTH(@Hoy), 1);
    WHILE @FechaMes <= @FinMes
    BEGIN
        IF @FechaMes < @Lunes OR @FechaMes > DATEADD(day, 4, @Lunes)
        BEGIN
            SET @Hora = TIMEFROMPARTS(9 + (@i % 7), (@i % 2) * 30, 0);
            SET @Estado = CASE WHEN @FechaMes < @Hoy THEN N'Completada' ELSE N'Confirmada' END;
            SET @Modalidad = CASE WHEN @i % 5 = 0 THEN N'VIRTUAL' ELSE N'PRESENCIAL' END;
            SET @TeacherId = (SELECT IdDocente FROM @Teachers WHERE rn = (@i % (SELECT COUNT(*) FROM @Teachers)) + 1);
            SET @RelationId = (SELECT IdEstudianteApoderado FROM @Relations WHERE rn = (@i % (SELECT COUNT(*) FROM @Relations)) + 1);
            SET @AulaId = (SELECT IdAula FROM @Aulas WHERE rn = (@i % (SELECT COUNT(*) FROM @Aulas)) + 1);
            SET @Motivo = (SELECT Motivo FROM @Motivos WHERE rn = (@i % 10) + 1);
            SET @EstadoId = (SELECT IdEstadoCita FROM dbo.EstadoCita WHERE Nombre = @Estado);
            INSERT INTO dbo.Cita
                (IdEstudianteApoderado, IdDocente, IdEstadoCita, Fecha, HoraInicio, HoraFin,
                 Modalidad, Motivo, RegistradoPorIdUsuario, IdAula, Activo)
            VALUES (@RelationId, @TeacherId, @EstadoId, @FechaMes, @Hora, DATEADD(minute, 30, @Hora),
                    @Modalidad, @Motivo, @AdminId, @AulaId, 1);
            SET @CitaId = SCOPE_IDENTITY();
            INSERT INTO dbo.HistorialCita (IdCita, IdUsuario, Evento, EstadoAnterior, EstadoNuevo, Detalle)
            VALUES (@CitaId, @AdminId, N'ESTADO', NULL, @Estado, N'Datos de demostración');
            IF @Estado = N'Completada'
                INSERT INTO dbo.AsistenciaCita (IdCita, Asistio, Observacion, RegistradoPorIdUsuario)
                VALUES (@CitaId, 1, N'Registro de demostración', @AdminId);
            SET @i += 1;
        END
        SET @FechaMes = DATEADD(day, 3, @FechaMes);
    END

    -- Una cancelada
    INSERT INTO dbo.Cita
        (IdEstudianteApoderado, IdDocente, IdEstadoCita, Fecha, HoraInicio, HoraFin,
         Modalidad, Motivo, RegistradoPorIdUsuario, IdAula, Activo)
    SELECT TOP 1 @RelationId, @TeacherId,
           (SELECT IdEstadoCita FROM dbo.EstadoCita WHERE Nombre = N'Cancelada'),
           DATEADD(day, 1, @Lunes), '15:00', '15:30', N'PRESENCIAL',
           N'Cancelada por la familia', @AdminId, @AulaId, 1
    FROM @Relations, @Teachers, @Aulas;
END
ELSE
    PRINT 'Ya hay 5+ citas esta semana; se omite la siembra de citas.';

/* ---------- 5. Backfill de asistencias para citas pasadas ---------- */
INSERT INTO dbo.AsistenciaCita (IdCita, Asistio, Observacion, RegistradoPorIdUsuario)
SELECT c.IdCita, CASE WHEN ec.Nombre = N'Completada' THEN 1 ELSE 0 END,
       N'Registro de demostración', @AdminId
FROM dbo.Cita c
JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
WHERE c.Activo = 1 AND ec.Nombre IN (N'Completada', N'No asistió')
  AND NOT EXISTS (SELECT 1 FROM dbo.AsistenciaCita a WHERE a.IdCita = c.IdCita);

/* ---------- 6. Tareas ---------- */
IF (SELECT COUNT(*) FROM dbo.Tarea WHERE Activo = 1) < 8
BEGIN
    DECLARE @Tareas TABLE (Titulo nvarchar(160), Descripcion nvarchar(1000), Estado nvarchar(20),
                           Prioridad tinyint, OffsetDias int);
    INSERT INTO @Tareas VALUES
        (N'Confirmar asistencia del lunes', N'Revisar lista de confirmadas', N'En proceso', 1, 1),
        (N'Actualizar disponibilidad docente', N'Aula 203 · tarde', N'Por iniciar', 2, 2),
        (N'Enviar recordatorios de citas', N'Correo a apoderados', N'Por revisar', 1, 3),
        (N'Revisar bloqueos de dirección', N'Semana actual', N'Completado', 3, -3),
        (N'Preparar informe semanal', N'Para dirección', N'En proceso', 2, 4),
        (N'Actualizar plano del colegio', N'Nuevas aulas 205-206', N'Por iniciar', 3, 5),
        (N'Verificar registros de asistencia', N'Citas de la semana', N'Por revisar', 1, 6),
        (N'Capacitación de docentes', N'Uso del planificador', N'Completado', 2, -2);
    INSERT INTO dbo.Tarea (Titulo, Descripcion, Estado, Prioridad, FechaVencimiento, CreadoPorIdUsuario, Activo)
    SELECT t.Titulo, t.Descripcion, t.Estado, t.Prioridad, DATEADD(day, t.OffsetDias, @Hoy), @AdminId, 1
    FROM @Tareas t
    WHERE NOT EXISTS (SELECT 1 FROM dbo.Tarea x WHERE x.Titulo = t.Titulo);
END

/* ---------- 7. Bloqueos de demostración ---------- */
DECLARE @Viernes date = DATEADD(day, 4, @Lunes);
INSERT INTO dbo.BloqueoDocente (IdDocente, Inicio, Fin, Motivo, RegistradoPorIdUsuario)
SELECT TOP 3 d.IdDocente, @Viernes + '16:00', @Viernes + '17:00', N'Reunión de departamento', @AdminId
FROM dbo.Docente d
WHERE d.Activo = 1
  AND NOT EXISTS (SELECT 1 FROM dbo.BloqueoDocente b
                  WHERE b.IdDocente = d.IdDocente AND b.Motivo = N'Reunión de departamento');

PRINT 'Seed de demostración completado.';
