IF COL_LENGTH(N'dbo.Aula', N'Pabellon') IS NULL
    ALTER TABLE dbo.Aula ADD Pabellon nvarchar(60) NOT NULL
        CONSTRAINT DF_Aula_Pabellon DEFAULT N'Principal';
GO

IF COL_LENGTH(N'dbo.Aula', N'EstadoOperativo') IS NULL
    ALTER TABLE dbo.Aula ADD EstadoOperativo varchar(24) NOT NULL
        CONSTRAINT DF_Aula_EstadoOperativo DEFAULT 'OPERATIVO';
GO

IF COL_LENGTH(N'dbo.Aula', N'VersionFila') IS NULL
    ALTER TABLE dbo.Aula ADD VersionFila rowversion NOT NULL;
GO

IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = N'CK_Aula_EstadoOperativo')
    ALTER TABLE dbo.Aula ADD CONSTRAINT CK_Aula_EstadoOperativo
        CHECK (EstadoOperativo IN ('OPERATIVO', 'MANTENIMIENTO', 'FUERA_SERVICIO'));
GO

IF OBJECT_ID(N'dbo.JornadaInstitucional', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.JornadaInstitucional (
        IdJornada int IDENTITY(1,1) NOT NULL CONSTRAINT PK_JornadaInstitucional PRIMARY KEY,
        Nombre nvarchar(80) NOT NULL,
        DiaSemana tinyint NOT NULL,
        HoraInicio time(0) NOT NULL,
        HoraFin time(0) NOT NULL,
        Activa bit NOT NULL CONSTRAINT DF_JornadaInstitucional_Activa DEFAULT 1,
        VersionFila rowversion NOT NULL,
        CONSTRAINT CK_JornadaInstitucional_Dia CHECK (DiaSemana BETWEEN 1 AND 7),
        CONSTRAINT CK_JornadaInstitucional_Horas CHECK (HoraInicio < HoraFin)
    );
END;
GO

IF OBJECT_ID(N'dbo.ReglaInstitucional', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.ReglaInstitucional (
        IdRegla tinyint NOT NULL CONSTRAINT PK_ReglaInstitucional PRIMARY KEY,
        DuracionBaseMinutos smallint NOT NULL,
        AnticipacionMinimaMinutos smallint NOT NULL,
        ToleranciaMinutos smallint NOT NULL,
        VersionFila rowversion NOT NULL,
        CONSTRAINT CK_ReglaInstitucional_Duracion CHECK (DuracionBaseMinutos BETWEEN 5 AND 240),
        CONSTRAINT CK_ReglaInstitucional_Anticipacion CHECK (AnticipacionMinimaMinutos BETWEEN 0 AND 43200),
        CONSTRAINT CK_ReglaInstitucional_Tolerancia CHECK (ToleranciaMinutos BETWEEN 0 AND 180)
    );
    INSERT INTO dbo.ReglaInstitucional
        (IdRegla, DuracionBaseMinutos, AnticipacionMinimaMinutos, ToleranciaMinutos)
    VALUES (1, 30, 60, 10);
END;
GO
