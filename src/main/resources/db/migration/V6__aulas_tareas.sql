-- Ambientes / aulas del colegio
IF OBJECT_ID(N'dbo.Aula', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.Aula (
        IdAula int IDENTITY(1,1) NOT NULL CONSTRAINT PK_Aula PRIMARY KEY,
        Nombre nvarchar(60) NOT NULL,
        Piso nvarchar(20) NOT NULL,
        Tipo nvarchar(30) NOT NULL CONSTRAINT DF_Aula_Tipo DEFAULT N'AULA',
        Capacidad smallint NULL,
        Activo bit NOT NULL CONSTRAINT DF_Aula_Activo DEFAULT 1,
        CONSTRAINT UQ_Aula_Nombre UNIQUE (Nombre)
    );
END;
GO

IF NOT EXISTS (SELECT 1 FROM dbo.Aula)
    INSERT INTO dbo.Aula (Nombre, Piso, Tipo, Capacidad) VALUES
        (N'Aula 101', N'Planta 1', N'AULA', 30), (N'Aula 102', N'Planta 1', N'AULA', 30),
        (N'Aula 103', N'Planta 1', N'AULA', 35), (N'Aula 104', N'Planta 1', N'AULA', 30),
        (N'Aula 105', N'Planta 1', N'AULA', 30), (N'Aula 106', N'Planta 1', N'AULA', 35),
        (N'Aula 201', N'Planta 2', N'AULA', 30), (N'Aula 202', N'Planta 2', N'AULA', 30),
        (N'Aula 203', N'Planta 2', N'AULA', 35), (N'Aula 204', N'Planta 2', N'AULA', 30),
        (N'Aula 205', N'Planta 2', N'AULA', 30), (N'Aula 206', N'Planta 2', N'AULA', 35),
        (N'Sala de Profesores', N'Planta 1', N'SALA', NULL),
        (N'Dirección', N'Planta 1', N'DIRECCION', NULL),
        (N'Secretaría', N'Planta 1', N'SECRETARIA', NULL),
        (N'Módulo Virtual', N'Planta 1', N'VIRTUAL', NULL);
GO

IF COL_LENGTH('dbo.Docente', 'IdAula') IS NULL
    ALTER TABLE dbo.Docente ADD IdAula int NULL;
GO

IF COL_LENGTH('dbo.Docente', 'IdAula') IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM sys.foreign_keys WHERE name = N'FK_Docente_Aula')
    ALTER TABLE dbo.Docente ADD CONSTRAINT FK_Docente_Aula
        FOREIGN KEY (IdAula) REFERENCES dbo.Aula(IdAula);
GO

IF COL_LENGTH('dbo.Cita', 'IdAula') IS NULL
    ALTER TABLE dbo.Cita ADD IdAula int NULL;
GO

IF COL_LENGTH('dbo.Cita', 'IdAula') IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM sys.foreign_keys WHERE name = N'FK_Cita_Aula')
    ALTER TABLE dbo.Cita ADD CONSTRAINT FK_Cita_Aula
        FOREIGN KEY (IdAula) REFERENCES dbo.Aula(IdAula);
GO

-- Tablero de seguimiento (Kanban)
IF OBJECT_ID(N'dbo.Tarea', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.Tarea (
        IdTarea int IDENTITY(1,1) NOT NULL CONSTRAINT PK_Tarea PRIMARY KEY,
        Titulo nvarchar(160) NOT NULL,
        Descripcion nvarchar(1000) NULL,
        Estado nvarchar(20) NOT NULL CONSTRAINT DF_Tarea_Estado DEFAULT N'Por iniciar',
        Prioridad tinyint NOT NULL CONSTRAINT DF_Tarea_Prioridad DEFAULT 2,
        FechaVencimiento date NULL,
        IdCita int NULL,
        CreadoPorIdUsuario int NOT NULL,
        FechaCreacion datetime2(3) NOT NULL CONSTRAINT DF_Tarea_Fecha DEFAULT SYSUTCDATETIME(),
        FechaActualizacion datetime2(3) NOT NULL CONSTRAINT DF_Tarea_Actualizacion DEFAULT SYSUTCDATETIME(),
        Activo bit NOT NULL CONSTRAINT DF_Tarea_Activo DEFAULT 1,
        CONSTRAINT FK_Tarea_Cita FOREIGN KEY (IdCita) REFERENCES dbo.Cita(IdCita),
        CONSTRAINT FK_Tarea_Usuario FOREIGN KEY (CreadoPorIdUsuario) REFERENCES dbo.Usuario(IdUsuario),
        CONSTRAINT CK_Tarea_Estado CHECK (Estado IN (N'Por iniciar', N'En proceso', N'Por revisar', N'Completado')),
        CONSTRAINT CK_Tarea_Prioridad CHECK (Prioridad BETWEEN 0 AND 3)
    );
    CREATE INDEX IX_Tarea_Estado ON dbo.Tarea (Estado, Activo, FechaVencimiento);
END;
GO
