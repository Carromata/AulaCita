IF COL_LENGTH('dbo.Estudiante', 'CodigoEstudiante') IS NULL
    ALTER TABLE dbo.Estudiante ADD CodigoEstudiante nvarchar(30) NULL;
GO

SET QUOTED_IDENTIFIER ON;
IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = N'UQ_Estudiante_Codigo' AND object_id = OBJECT_ID(N'dbo.Estudiante'))
    CREATE UNIQUE INDEX UQ_Estudiante_Codigo
        ON dbo.Estudiante (CodigoEstudiante) WHERE CodigoEstudiante IS NOT NULL;
GO
