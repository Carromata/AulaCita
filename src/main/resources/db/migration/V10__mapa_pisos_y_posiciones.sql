IF COL_LENGTH(N'dbo.Aula', N'PisoNumero') IS NULL
BEGIN
    ALTER TABLE dbo.Aula ADD PisoNumero int NOT NULL
        CONSTRAINT DF_Aula_PisoNumero DEFAULT 1;
END;
GO

IF COL_LENGTH(N'dbo.Aula', N'PosX') IS NULL
    ALTER TABLE dbo.Aula ADD PosX int NULL;
GO

IF COL_LENGTH(N'dbo.Aula', N'PosY') IS NULL
    ALTER TABLE dbo.Aula ADD PosY int NULL;
GO

UPDATE dbo.Aula
SET PisoNumero = CASE
    WHEN TRY_CONVERT(int, NULLIF(REPLACE(LTRIM(RTRIM(Piso)), N'Planta ', N''), N'')) BETWEEN 1 AND 20
        THEN TRY_CONVERT(int, NULLIF(REPLACE(LTRIM(RTRIM(Piso)), N'Planta ', N''), N''))
    ELSE 1
END;
GO

IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = N'CK_Aula_PisoNumero')
    ALTER TABLE dbo.Aula ADD CONSTRAINT CK_Aula_PisoNumero CHECK (PisoNumero BETWEEN 1 AND 20);
GO

IF EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = N'CK_Aula_EstadoOperativo')
    ALTER TABLE dbo.Aula DROP CONSTRAINT CK_Aula_EstadoOperativo;
GO

ALTER TABLE dbo.Aula ADD CONSTRAINT CK_Aula_EstadoOperativo
    CHECK (EstadoOperativo IN ('OPERATIVO', 'MANTENIMIENTO', 'FUERA_SERVICIO', 'OCUPADO'));
GO

UPDATE dbo.Aula
SET Pabellon = CASE
    WHEN Nombre LIKE N'Aula 1%' THEN N'Primaria'
    WHEN Nombre LIKE N'Aula 2%' OR Nombre LIKE N'Laboratorio%' OR Nombre = N'Sala de Cómputo' THEN N'Secundaria'
    ELSE N'Atención'
END
WHERE Pabellon = N'Principal';
GO

INSERT INTO dbo.Aula (Nombre, Piso, PisoNumero, Pabellon, Tipo, Capacidad)
SELECT source.Nombre, N'Planta 2', 2, N'Secundaria', source.Tipo, source.Capacidad
FROM (VALUES
    (N'Aula 207', N'AULA', 30),
    (N'Aula 208', N'AULA', 30),
    (N'Laboratorio de Ciencias', N'SALA', 28),
    (N'Sala de Cómputo', N'SALA', 32),
    (N'Laboratorio de Inglés', N'SALA', 24)
) AS source(Nombre, Tipo, Capacidad)
WHERE NOT EXISTS (SELECT 1 FROM dbo.Aula currentRoom WHERE currentRoom.Nombre = source.Nombre);
GO

INSERT INTO dbo.Aula (Nombre, Piso, PisoNumero, Pabellon, Tipo, Capacidad)
SELECT source.Nombre, N'Planta 3', 3, source.Pabellon, source.Tipo, source.Capacidad
FROM (VALUES
    (N'Sala de Reuniones', N'Atención', N'SALA', 16),
    (N'Psicopedagogía', N'Atención', N'SALA', 8),
    (N'Auditorio', N'Atención', N'SALA', 120),
    (N'Aula 301', N'Secundaria', N'AULA', 30),
    (N'Aula 302', N'Secundaria', N'AULA', 30),
    (N'Aula 303', N'Secundaria', N'AULA', 30),
    (N'Aula 304', N'Secundaria', N'AULA', 30)
) AS source(Nombre, Pabellon, Tipo, Capacidad)
WHERE NOT EXISTS (SELECT 1 FROM dbo.Aula currentRoom WHERE currentRoom.Nombre = source.Nombre);
GO

WITH OrderedRooms AS (
    SELECT IdAula, ROW_NUMBER() OVER (PARTITION BY PisoNumero, Pabellon ORDER BY Nombre, IdAula) - 1 AS Position
    FROM dbo.Aula
)
UPDATE room
SET PosX = ordered.Position % 4,
    PosY = ordered.Position / 4
FROM dbo.Aula room
JOIN OrderedRooms ordered ON ordered.IdAula = room.IdAula
WHERE room.PosX IS NULL OR room.PosY IS NULL;
GO
