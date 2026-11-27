IF COL_LENGTH(N'dbo.Docente', N'NivelOperativo') IS NULL
    ALTER TABLE dbo.Docente ADD NivelOperativo nvarchar(30) NULL;
GO

IF COL_LENGTH(N'dbo.Docente', N'AreaOperativa') IS NULL
    ALTER TABLE dbo.Docente ADD AreaOperativa nvarchar(80) NULL;
GO

IF NOT EXISTS (SELECT 1 FROM dbo.Rol WHERE Nombre = N'Coordinador')
    INSERT INTO dbo.Rol (Nombre) VALUES (N'Coordinador');
GO
