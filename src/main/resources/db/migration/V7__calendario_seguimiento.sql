IF NOT EXISTS (SELECT 1 FROM dbo.EstadoCita WHERE Nombre = N'En atención')
    INSERT INTO dbo.EstadoCita (Nombre) VALUES (N'En atención');
GO

IF OBJECT_ID(N'dbo.EventoCalendario', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.EventoCalendario (
        IdEvento int IDENTITY(1,1) NOT NULL CONSTRAINT PK_EventoCalendario PRIMARY KEY,
        Titulo nvarchar(160) NOT NULL,
        Descripcion nvarchar(1000) NULL,
        Inicio datetimeoffset(3) NOT NULL,
        Fin datetimeoffset(3) NOT NULL,
        TodoElDia bit NOT NULL CONSTRAINT DF_EventoCalendario_TodoElDia DEFAULT 0,
        Visibilidad varchar(20) NOT NULL,
        CreadoPorIdUsuario int NOT NULL,
        Activo bit NOT NULL CONSTRAINT DF_EventoCalendario_Activo DEFAULT 1,
        VersionFila rowversion NOT NULL,
        CONSTRAINT FK_EventoCalendario_Usuario FOREIGN KEY (CreadoPorIdUsuario)
            REFERENCES dbo.Usuario(IdUsuario),
        CONSTRAINT CK_EventoCalendario_Rango CHECK (Inicio < Fin),
        CONSTRAINT CK_EventoCalendario_Visibilidad
            CHECK (Visibilidad IN ('INSTITUCIONAL', 'EQUIPO', 'PRIVADO'))
    );
    CREATE INDEX IX_EventoCalendario_Inicio ON dbo.EventoCalendario (Activo, Inicio, Fin);
END;
GO

IF OBJECT_ID(N'dbo.CasoSeguimiento', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.CasoSeguimiento (
        IdCaso int IDENTITY(1,1) NOT NULL CONSTRAINT PK_CasoSeguimiento PRIMARY KEY,
        IdEstudiante int NOT NULL,
        ResponsableIdUsuario int NOT NULL,
        Titulo nvarchar(160) NOT NULL,
        Estado varchar(20) NOT NULL CONSTRAINT DF_CasoSeguimiento_Estado DEFAULT 'ABIERTO',
        FechaLimite date NULL,
        Activo bit NOT NULL CONSTRAINT DF_CasoSeguimiento_Activo DEFAULT 1,
        VersionFila rowversion NOT NULL,
        FechaCreacion datetime2(3) NOT NULL CONSTRAINT DF_CasoSeguimiento_Fecha DEFAULT SYSUTCDATETIME(),
        CONSTRAINT FK_CasoSeguimiento_Estudiante FOREIGN KEY (IdEstudiante)
            REFERENCES dbo.Estudiante(IdEstudiante),
        CONSTRAINT FK_CasoSeguimiento_Responsable FOREIGN KEY (ResponsableIdUsuario)
            REFERENCES dbo.Usuario(IdUsuario),
        CONSTRAINT CK_CasoSeguimiento_Estado CHECK (Estado IN ('ABIERTO', 'EN_SEGUIMIENTO', 'CERRADO'))
    );
    CREATE INDEX IX_CasoSeguimiento_Estudiante ON dbo.CasoSeguimiento (IdEstudiante, Activo, FechaLimite);
END;
GO

IF OBJECT_ID(N'dbo.CasoSeguimientoCita', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.CasoSeguimientoCita (
        IdCaso int NOT NULL,
        IdCita int NOT NULL,
        CONSTRAINT PK_CasoSeguimientoCita PRIMARY KEY (IdCaso, IdCita),
        CONSTRAINT FK_CasoSeguimientoCita_Caso FOREIGN KEY (IdCaso)
            REFERENCES dbo.CasoSeguimiento(IdCaso),
        CONSTRAINT FK_CasoSeguimientoCita_Cita FOREIGN KEY (IdCita)
            REFERENCES dbo.Cita(IdCita)
    );
END;
GO

IF OBJECT_ID(N'dbo.NotaCasoSeguimiento', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.NotaCasoSeguimiento (
        IdNota int IDENTITY(1,1) NOT NULL CONSTRAINT PK_NotaCasoSeguimiento PRIMARY KEY,
        IdCaso int NOT NULL,
        Texto nvarchar(2000) NOT NULL,
        Visibilidad varchar(20) NOT NULL,
        AutorIdUsuario int NOT NULL,
        FechaRegistro datetime2(3) NOT NULL CONSTRAINT DF_NotaCaso_Fecha DEFAULT SYSUTCDATETIME(),
        CONSTRAINT FK_NotaCaso_Caso FOREIGN KEY (IdCaso) REFERENCES dbo.CasoSeguimiento(IdCaso),
        CONSTRAINT FK_NotaCaso_Autor FOREIGN KEY (AutorIdUsuario) REFERENCES dbo.Usuario(IdUsuario),
        CONSTRAINT CK_NotaCaso_Visibilidad CHECK (Visibilidad IN ('RESPONSABLES', 'DIRECCION'))
    );
    CREATE INDEX IX_NotaCaso_CasoFecha ON dbo.NotaCasoSeguimiento (IdCaso, FechaRegistro);
END;
GO
