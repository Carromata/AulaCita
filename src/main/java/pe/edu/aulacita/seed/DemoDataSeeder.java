package pe.edu.aulacita.seed;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Siembra datos de demostración idempotentes para que todos los módulos
 * (timeline, mapa, calendario, kanban, equipo, reportes) se vean llenos.
 * Solo actúa cuando hay menos de 5 citas en la semana actual.
 * Desactivar con aulacita.demo-seed=false.
 */
@Component
@ConditionalOnProperty(name = "aulacita.demo-seed", havingValue = "true", matchIfMissing = true)
public class DemoDataSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    @Value("${aulacita.demo-credentials:false}")
    private boolean seedDemoCredentials;

    @Autowired
    @Lazy
    private DemoDataSeeder self;

    public DemoDataSeeder(JdbcTemplate jdbc, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.encoder = encoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            normalizeColumns();
            self.seed();
        } catch (Exception ex) {
            if (seedDemoCredentials) {
                throw new IllegalStateException("No se pudieron preparar las cuentas de demostración.", ex);
            }
            log.warn("DemoDataSeeder omitido: {}", ex.getMessage());
        }
    }

    private void normalizeColumns() {
        normalizeAvailabilityColumns();
        jdbc.execute("""
                IF COL_LENGTH('dbo.AsistenciaCita', 'AsistioApoderado') IS NOT NULL
                   AND COL_LENGTH('dbo.AsistenciaCita', 'Asistio') IS NULL
                    EXEC sp_rename 'dbo.AsistenciaCita.AsistioApoderado', 'Asistio', 'COLUMN'
                """);
    }

    /** La BD local/Somee puede tener nombres de columna antiguos en DisponibilidadDocente. */
    private void normalizeAvailabilityColumns() {
        jdbc.execute("""
                IF (COL_LENGTH('dbo.DisponibilidadDocente', 'FechaInicioVigencia') IS NOT NULL
                    OR COL_LENGTH('dbo.DisponibilidadDocente', 'FechaFinVigencia') IS NOT NULL
                    OR COL_LENGTH('dbo.DisponibilidadDocente', 'DuracionCitaMinutos') IS NOT NULL)
                BEGIN
                    DECLARE @drop NVARCHAR(MAX) = N'';
                    SELECT @drop += N'ALTER TABLE dbo.DisponibilidadDocente DROP CONSTRAINT ' + QUOTENAME(name) + N';'
                    FROM sys.check_constraints
                    WHERE parent_object_id = OBJECT_ID('dbo.DisponibilidadDocente');
                    EXEC sp_executesql @drop;
                    IF COL_LENGTH('dbo.DisponibilidadDocente', 'FechaInicioVigencia') IS NOT NULL
                        EXEC sp_rename 'dbo.DisponibilidadDocente.FechaInicioVigencia', 'VigenteDesde', 'COLUMN';
                    IF COL_LENGTH('dbo.DisponibilidadDocente', 'FechaFinVigencia') IS NOT NULL
                        EXEC sp_rename 'dbo.DisponibilidadDocente.FechaFinVigencia', 'VigenteHasta', 'COLUMN';
                    IF COL_LENGTH('dbo.DisponibilidadDocente', 'DuracionCitaMinutos') IS NOT NULL
                        EXEC sp_rename 'dbo.DisponibilidadDocente.DuracionCitaMinutos', 'DuracionMinutos', 'COLUMN';
                    IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = 'CK_Disponibilidad_Dia'
                                   AND parent_object_id = OBJECT_ID('dbo.DisponibilidadDocente'))
                        ALTER TABLE dbo.DisponibilidadDocente ADD CONSTRAINT CK_Disponibilidad_Dia
                            CHECK (DiaSemana BETWEEN 1 AND 7);
                    IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = 'CK_Disponibilidad_Horas'
                                   AND parent_object_id = OBJECT_ID('dbo.DisponibilidadDocente'))
                        ALTER TABLE dbo.DisponibilidadDocente ADD CONSTRAINT CK_Disponibilidad_Horas
                            CHECK (HoraInicio < HoraFin);
                    IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = 'CK_Disponibilidad_Vigencia'
                                   AND parent_object_id = OBJECT_ID('dbo.DisponibilidadDocente'))
                        ALTER TABLE dbo.DisponibilidadDocente ADD CONSTRAINT CK_Disponibilidad_Vigencia
                            CHECK (VigenteHasta IS NULL OR VigenteHasta >= VigenteDesde);
                    IF NOT EXISTS (SELECT 1 FROM sys.check_constraints WHERE name = 'CK_Disponibilidad_Duracion'
                                   AND parent_object_id = OBJECT_ID('dbo.DisponibilidadDocente'))
                        ALTER TABLE dbo.DisponibilidadDocente ADD CONSTRAINT CK_Disponibilidad_Duracion
                            CHECK (DuracionMinutos BETWEEN 5 AND 240);
                END
                """);
    }

    @Transactional
    public void seed() {
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        if (seedDemoCredentials) {
            ensureDemoStaffAccounts();
        }
        Integer adminId = adminUserId();
        if (adminId == null) {
            log.warn("DemoDataSeeder: no hay usuario administrador; se omite.");
            return;
        }

        assignClassrooms();
        ensureGradeSections();
        ensurePeople(today, adminId);
        if (seedDemoCredentials) {
            ensureDemoOperationalAccounts();
        }
        ensureTeacherUsers();
        ensureAvailability(today);

        List<CitaSpec> citas = buildCitas(today);
        insertCitas(citas, adminId);
        int inserted = citas.size();
        backfillAttendance(adminId);
        seedTasks(adminId);
        seedBlocks(adminId);
        log.warn("DemoDataSeeder: {} citas insertadas; datos demo completados.", inserted);
    }

    private void ensureDemoStaffAccounts() {
        jdbc.execute("""
                IF NOT EXISTS (SELECT 1 FROM dbo.Rol WHERE Nombre=N'Administrador')
                    INSERT INTO dbo.Rol (Nombre) VALUES (N'Administrador')
                """);
        jdbc.execute("""
                IF NOT EXISTS (SELECT 1 FROM dbo.Rol WHERE Nombre=N'Secretaria')
                    INSERT INTO dbo.Rol (Nombre) VALUES (N'Secretaria')
                """);
        upsertDemoUser("admin@aulacita.demo", "Administrador", "Admin", "AulaCita");
        upsertDemoUser("secretaria@aulacita.demo", "Secretaria", "Secretaría", "Demo");
    }

    private void ensureDemoOperationalAccounts() {
        int teacherUserId = upsertDemoUser("docente1@aulacita.demo", "Docente", "Docente", "Demo");
        Integer teacherId = jdbc.query("""
                SELECT IdDocente FROM dbo.Docente WHERE IdUsuario=?
                """, rs -> rs.next() ? rs.getInt(1) : null, teacherUserId);
        if (teacherId == null) {
            teacherId = jdbc.queryForObject("""
                    INSERT INTO dbo.Docente (IdUsuario,Activo) OUTPUT INSERTED.IdDocente VALUES (?,1)
                    """, Integer.class, teacherUserId);
        } else {
            jdbc.update("UPDATE dbo.Docente SET Activo=1 WHERE IdDocente=?", teacherId);
        }
        jdbc.update("""
                UPDATE dbo.Docente
                SET IdAula=(SELECT TOP 1 IdAula FROM dbo.Aula WHERE Activo=1 AND Tipo=N'AULA' ORDER BY IdAula)
                WHERE IdDocente=? AND IdAula IS NULL
                """, teacherId);

        int guardianUserId = upsertDemoUser("apoderado1@aulacita.demo", "Apoderado", "Apoderado", "Demo");
        Integer guardianId = jdbc.query("""
                SELECT IdApoderado FROM dbo.Apoderado WHERE IdUsuario=?
                """, rs -> rs.next() ? rs.getInt(1) : null, guardianUserId);
        if (guardianId == null) {
            guardianId = jdbc.queryForObject("""
                    INSERT INTO dbo.Apoderado (IdUsuario,Activo) OUTPUT INSERTED.IdApoderado VALUES (?,1)
                    """, Integer.class, guardianUserId);
        } else {
            jdbc.update("UPDATE dbo.Apoderado SET Activo=1 WHERE IdApoderado=?", guardianId);
        }

        Integer studentId = jdbc.query("""
                SELECT TOP 1 IdEstudiante FROM dbo.Estudiante WHERE Activo=1 ORDER BY IdEstudiante
                """, rs -> rs.next() ? rs.getInt(1) : null);
        if (studentId == null) {
            Integer gradeId = jdbc.query("""
                    SELECT TOP 1 IdGradoSeccion FROM dbo.GradoSeccion WHERE Activo=1 ORDER BY IdGradoSeccion
                    """, rs -> rs.next() ? rs.getInt(1) : null);
            if (gradeId == null) {
                throw new IllegalStateException("No existe un grado activo para el usuario apoderado de demostración.");
            }
            studentId = jdbc.queryForObject("""
                    INSERT INTO dbo.Estudiante
                        (IdGradoSeccion,Nombres,ApellidoPaterno,Activo)
                    OUTPUT INSERTED.IdEstudiante VALUES (?,N'Estudiante',N'Demo',1)
                    """, Integer.class, gradeId);
        }
        jdbc.update("""
                IF EXISTS (SELECT 1 FROM dbo.EstudianteApoderado WHERE IdEstudiante=? AND IdApoderado=?)
                    UPDATE dbo.EstudianteApoderado
                    SET Activo=1,PuedeReservar=1 WHERE IdEstudiante=? AND IdApoderado=?
                ELSE
                    INSERT INTO dbo.EstudianteApoderado
                        (IdEstudiante,IdApoderado,Parentesco,PuedeReservar,Activo)
                    VALUES (?,?,'Tutor',1,1)
                """, studentId, guardianId, studentId, guardianId, studentId, guardianId);
    }

    private int upsertDemoUser(String email, String roleName, String firstName, String lastName) {
        Integer roleId = jdbc.query("""
                SELECT IdRol FROM dbo.Rol WHERE Nombre=?
                """, rs -> rs.next() ? rs.getInt(1) : null, roleName);
        if (roleId == null) {
            roleId = jdbc.queryForObject("""
                    INSERT INTO dbo.Rol (Nombre) OUTPUT INSERTED.IdRol VALUES (?)
                    """, Integer.class, roleName);
        }
        String hash = encoder.encode("AulaCitaDemo2026!");
        Integer userId = jdbc.query("""
                SELECT IdUsuario FROM dbo.Usuario WHERE LOWER(Correo)=LOWER(?)
                """, rs -> rs.next() ? rs.getInt(1) : null, email);
        if (userId == null) {
            return jdbc.queryForObject("""
                    INSERT INTO dbo.Usuario (IdRol,Nombres,ApellidoPaterno,Correo,PasswordHash,Activo)
                    OUTPUT INSERTED.IdUsuario VALUES (?,?,?,?,?,1)
                    """, Integer.class, roleId, firstName, lastName, email, hash);
        }
        jdbc.update("""
                UPDATE dbo.Usuario
                SET IdRol=?,Nombres=?,ApellidoPaterno=?,PasswordHash=?,Activo=1
                WHERE IdUsuario=?
                """, roleId, firstName, lastName, hash, userId);
        return userId;
    }

    private void backfillAttendance(int adminId) {
        jdbc.update("""
                INSERT INTO dbo.AsistenciaCita (IdCita, Asistio, Observacion, RegistradoPorIdUsuario)
                SELECT c.IdCita,
                       CASE WHEN ec.Nombre = N'Completada' THEN 1 ELSE 0 END,
                       N'Registro de demostración', ?
                FROM dbo.Cita c
                JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                WHERE c.Activo = 1 AND ec.Nombre IN (N'Completada', N'No asistió')
                  AND NOT EXISTS (SELECT 1 FROM dbo.AsistenciaCita a WHERE a.IdCita = c.IdCita)
                """, adminId);
    }

    private Integer adminUserId() {
        List<Integer> ids = jdbc.queryForList("""
                SELECT TOP 1 u.IdUsuario
                FROM dbo.Usuario u JOIN dbo.Rol r ON r.IdRol = u.IdRol
                WHERE u.Activo = 1 AND r.Nombre IN (N'SuperAdministrador', N'Administrador')
                ORDER BY CASE r.Nombre WHEN N'SuperAdministrador' THEN 0 ELSE 1 END
                """, Integer.class);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private void assignClassrooms() {
        jdbc.execute("""
                ;WITH t AS (
                    SELECT IdDocente, ROW_NUMBER() OVER (ORDER BY IdDocente) AS rn
                    FROM dbo.Docente WHERE Activo = 1 AND IdAula IS NULL),
                a AS (
                    SELECT IdAula, ROW_NUMBER() OVER (ORDER BY IdAula) AS rn
                    FROM dbo.Aula WHERE Activo = 1 AND Tipo = N'AULA')
                UPDATE d SET d.IdAula = a.IdAula
                FROM dbo.Docente d
                JOIN t ON t.IdDocente = d.IdDocente
                JOIN a ON a.rn = ((t.rn - 1) % (SELECT COUNT(*) FROM a)) + 1
                """);
    }

    /** Activa usuarios de docentes que quedaron inactivos/sin hash (mapa y /docentes los necesitan). */
    private void ensureTeacherUsers() {
        List<Integer> ids = jdbc.queryForList("""
                SELECT d.IdUsuario FROM dbo.Docente d
                JOIN dbo.Usuario u ON u.IdUsuario = d.IdUsuario
                WHERE d.Activo = 1 AND (u.Activo = 0 OR u.PasswordHash IS NULL)
                """, Integer.class);
        String hash = encoder.encode("docente" + System.currentTimeMillis() + "Aula2026!");
        for (int id : ids) {
            jdbc.update("UPDATE dbo.Usuario SET PasswordHash = ?, Activo = 1 WHERE IdUsuario = ?", hash, id);
        }
        if (!ids.isEmpty()) log.warn("DemoDataSeeder: {} usuarios docente activados.", ids.size());
    }

    private void ensureAvailability(LocalDate today) {
        List<Integer> teachers = jdbc.queryForList(
                "SELECT IdDocente FROM dbo.Docente WHERE Activo = 1", Integer.class);
        for (int teacher : teachers) {
            for (int dow = 1; dow <= 5; dow++) {
                jdbc.update("""
                        IF NOT EXISTS (
                            SELECT 1 FROM dbo.DisponibilidadDocente
                            WHERE IdDocente = ? AND DiaSemana = ? AND Activo = 1)
                        INSERT INTO dbo.DisponibilidadDocente
                            (IdDocente, DiaSemana, HoraInicio, HoraFin, VigenteDesde, VigenteHasta, DuracionMinutos, Activo)
                        VALUES (?, ?, '08:00', '18:00', ?, NULL, 30, 1)
                        """, teacher, dow, teacher, dow, today.minusDays(60));
                jdbc.update("""
                        IF NOT EXISTS (
                            SELECT 1 FROM dbo.DisponibilidadDocente
                            WHERE IdDocente = ? AND DiaSemana = ? AND Activo = 1 AND HoraInicio <= '09:00')
                        INSERT INTO dbo.DisponibilidadDocente
                            (IdDocente, DiaSemana, HoraInicio, HoraFin, VigenteDesde, VigenteHasta, DuracionMinutos, Activo)
                        VALUES (?, ?, '08:00', '13:00', ?, NULL, 30, 1)
                        """, teacher, dow, teacher, dow, today.minusDays(60));
            }
        }
    }

    private void ensureGradeSections() {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM dbo.GradoSeccion", Integer.class) > 0) return;
        String[][] grades = {
                {"Primaria", "1", "A"}, {"Primaria", "2", "A"}, {"Primaria", "3", "A"},
                {"Primaria", "4", "A"}, {"Primaria", "5", "A"}, {"Primaria", "6", "A"},
                {"Secundaria", "1", "A"}, {"Secundaria", "2", "A"}, {"Secundaria", "3", "A"},
                {"Secundaria", "4", "A"}, {"Secundaria", "5", "A"}
        };
        for (String[] g : grades) {
            jdbc.update("""
                    IF NOT EXISTS (SELECT 1 FROM dbo.GradoSeccion WHERE Nivel=? AND Grado=? AND Seccion=?)
                    INSERT INTO dbo.GradoSeccion (Nivel, Grado, Seccion, Activo) VALUES (?,?,?,1)
                    """, g[0], g[1], g[2], g[0], g[1], g[2]);
        }
    }

    private void ensurePeople(LocalDate today, int adminId) {
        // Estudiantes + apoderados + relaciones si faltan
        int students = jdbc.queryForObject("SELECT COUNT(*) FROM dbo.Estudiante WHERE Activo=1", Integer.class);
        if (students >= 12) return;

        List<Integer> gradeIds = jdbc.queryForList(
                "SELECT IdGradoSeccion FROM dbo.GradoSeccion WHERE Activo=1 ORDER BY IdGradoSeccion", Integer.class);
        String[] first = {"Lucía", "Mateo", "Sofía", "Sebastián", "Valentina", "Diego", "Camila", "Joaquín",
                "Mariana", "Thiago", "Antonella", "Benjamín"};
        String[] last = {"Quispe", "Huamán", "Cárdenas", "Rojas", "Mendoza", "Vargas", "Flores", "Castillo",
                "Paredes", "Salazar", "Torres", "Gómez"};
        String[] parentesco = {"Madre", "Padre", "Tutor"};

        for (int i = 0; i < 12; i++) {
            int gradeId = gradeIds.get(i % gradeIds.size());
            String dni = String.format("%08d", 70000000 + i);
            Integer studentId = jdbc.queryForObject("""
                    SELECT IdEstudiante FROM dbo.Estudiante WHERE Dni = ?
                    """, Integer.class, dni);
            if (studentId == null) {
                jdbc.update("""
                        INSERT INTO dbo.Estudiante
                            (IdGradoSeccion, CodigoEstudiante, Nombres, ApellidoPaterno, ApellidoMaterno, Dni, Activo)
                        VALUES (?, ?, ?, ?, NULL, ?, 1)
                        """, gradeId, "EST-" + String.format("%03d", i + 1),
                        first[i], last[i], dni);
                studentId = jdbc.queryForObject(
                        "SELECT IdEstudiante FROM dbo.Estudiante WHERE Dni = ?", Integer.class, dni);
            }
            String email = String.format("apoderado%02d@aulacita.demo", i + 1);
            Integer guardianUser = jdbc.queryForObject("""
                    SELECT IdUsuario FROM dbo.Usuario WHERE Correo = ?
                    """, Integer.class, email);
            if (guardianUser == null) {
                Integer roleId = jdbc.queryForObject(
                        "SELECT IdRol FROM dbo.Rol WHERE Nombre = N'Apoderado'", Integer.class);
                jdbc.update("""
                        INSERT INTO dbo.Usuario (IdRol, Nombres, ApellidoPaterno, Correo, PasswordHash, Activo)
                        VALUES (?, ?, ?, ?, ?, 1)
                        """, roleId, "Apoderado", "Familia " + (i + 1), email,
                        encoder.encode("familia" + (i + 1) + "Aula2026!"));
                guardianUser = jdbc.queryForObject(
                        "SELECT IdUsuario FROM dbo.Usuario WHERE Correo = ?", Integer.class, email);
            }
            Integer guardianId = jdbc.queryForObject("""
                    SELECT IdApoderado FROM dbo.Apoderado WHERE IdUsuario = ?
                    """, Integer.class, guardianUser);
            if (guardianId == null) {
                jdbc.update("INSERT INTO dbo.Apoderado (IdUsuario, Activo) VALUES (?, 1)", guardianUser);
                guardianId = jdbc.queryForObject(
                        "SELECT IdApoderado FROM dbo.Apoderado WHERE IdUsuario = ?", Integer.class, guardianUser);
            }
            jdbc.update("""
                    IF NOT EXISTS (SELECT 1 FROM dbo.EstudianteApoderado WHERE IdEstudiante=? AND IdApoderado=?)
                    INSERT INTO dbo.EstudianteApoderado
                        (IdEstudiante, IdApoderado, Parentesco, PuedeReservar, Activo)
                    VALUES (?,?,?,1,1)
                    """, studentId, guardianId, studentId, guardianId, parentesco[i % parentesco.length]);
        }
    }

    private record CitaSpec(LocalDate date, LocalTime start, int teacherIdx, int relationIdx,
                            String estado, String modalidad, String motivo, int aulaId) {}

    private List<CitaSpec> buildCitas(LocalDate today) {
        List<Integer> teachers = jdbc.queryForList(
                "SELECT d.IdDocente FROM dbo.Docente d WHERE d.Activo=1 ORDER BY d.IdDocente", Integer.class);
        List<Integer> relations = jdbc.queryForList(
                "SELECT IdEstudianteApoderado FROM dbo.EstudianteApoderado WHERE Activo=1 ORDER BY IdEstudianteApoderado",
                Integer.class);
        List<Integer> aulas = jdbc.queryForList(
                "SELECT IdAula FROM dbo.Aula WHERE Activo=1 AND Tipo=N'AULA' ORDER BY IdAula", Integer.class);
        if (teachers.isEmpty() || relations.isEmpty()) return List.of();

        String[] motivos = {
                "Seguimiento de rendimiento", "Apoyo en matemática", "Lectura comprensiva",
                "Inglés conversacional", "Orientación vocacional", "Reunión de avance",
                "Fortalecimiento de hábitos", "Preparación de examen", "Proyecto escolar",
                "Consejería personalizada"
        };
        List<CitaSpec> specs = new ArrayList<>();
        int i = 0;

        // Semana actual: lunes a viernes
        LocalDate monday = startOfWeek(today);
        for (int day = 0; day < 5; day++) {
            LocalDate date = monday.plusDays(day);
            boolean past = date.isBefore(today);
            int perDay = date.equals(today) ? 4 : 3;
            for (int k = 0; k < perDay; k++) {
                LocalTime start = LocalTime.of(8 + ((i * 3 + k) % 9), (k % 2) * 30);
                String estado;
                if (past) estado = (k == 0) ? "No asistió" : "Completada";
                else if (date.equals(today)) estado = (k < 2) ? "Confirmada" : "Pendiente";
                else estado = (k == 0) ? "Pendiente" : "Confirmada";
                specs.add(new CitaSpec(date, start, i % teachers.size(), i % relations.size(),
                        estado, (i % 4 == 0) ? "VIRTUAL" : "PRESENCIAL",
                        motivos[i % motivos.length],
                        aulas.isEmpty() ? null : aulas.get(i % aulas.size())));
                i++;
            }
        }
        // Resto del mes actual para enriquecer calendario/reportes
        LocalDate firstOfMonth = today.withDayOfMonth(1);
        LocalDate lastOfMonth = today.withDayOfMonth(today.lengthOfMonth());
        for (LocalDate d = firstOfMonth; !d.isAfter(lastOfMonth); d = d.plusDays(3)) {
            if (d.isBefore(monday) || (d.isAfter(monday.plusDays(4)))) {
                LocalTime start = LocalTime.of(9 + (i % 7), (i % 2) * 30);
                specs.add(new CitaSpec(d, start, i % teachers.size(), i % relations.size(),
                        d.isBefore(today) ? "Completada" : "Confirmada",
                        (i % 5 == 0) ? "VIRTUAL" : "PRESENCIAL",
                        motivos[i % motivos.length],
                        aulas.isEmpty() ? null : aulas.get(i % aulas.size())));
                i++;
            }
        }
        // Una cancelada para que el filtro tenga datos
        if (!specs.isEmpty()) {
            CitaSpec base = specs.get(0);
            specs.add(new CitaSpec(base.date().plusDays(1), LocalTime.of(15, 0),
                    base.teacherIdx(), base.relationIdx(), "Cancelada", "PRESENCIAL",
                    "Cancelada por la familia", base.aulaId()));
        }
        return specs;
    }

    private void insertCitas(List<CitaSpec> specs, int adminId) {
        List<Integer> teachers = jdbc.queryForList(
                "SELECT IdDocente FROM dbo.Docente WHERE Activo=1 ORDER BY IdDocente", Integer.class);
        List<Integer> relations = jdbc.queryForList(
                "SELECT IdEstudianteApoderado FROM dbo.EstudianteApoderado WHERE Activo=1 ORDER BY IdEstudianteApoderado",
                Integer.class);
        for (CitaSpec s : specs) {
            Integer estadoId = jdbc.queryForObject(
                    "SELECT IdEstadoCita FROM dbo.EstadoCita WHERE Nombre = ?", Integer.class, s.estado());
            Integer teacherId = teachers.get(s.teacherIdx() % teachers.size());
            Integer relationId = relations.get(s.relationIdx() % relations.size());
            LocalTime end = s.start().plusMinutes(30);
            Integer existing = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM dbo.Cita
                    WHERE IdDocente = ? AND Fecha = ? AND CONVERT(time, HoraInicio) = CONVERT(time, ?)
                      AND Activo = 1
                    """, Integer.class, teacherId, s.date(), s.start());
            if (existing != null && existing > 0) continue;
            jdbc.update("""
                    INSERT INTO dbo.Cita
                        (IdEstudianteApoderado, IdDocente, IdEstadoCita, Fecha, HoraInicio, HoraFin,
                         Modalidad, Motivo, RegistradoPorIdUsuario, IdAula, Activo)
                    VALUES (?,?,?,?,?,?,?,?,?,?,1)
                    """, relationId, teacherId, estadoId, s.date(), s.start().toString(), end.toString(),
                    s.modalidad(), s.motivo(), adminId, s.aulaId());
            Integer citaId = jdbc.queryForObject("SELECT MAX(IdCita) FROM dbo.Cita", Integer.class);
            jdbc.update("""
                    INSERT INTO dbo.HistorialCita (IdCita, IdUsuario, Evento, EstadoAnterior, EstadoNuevo, Detalle)
                    VALUES (?, ?, 'ESTADO', NULL, ?, 'Datos de demostración')
                    """, citaId, adminId, s.estado());
            if ("Completada".equals(s.estado()) || "No asistió".equals(s.estado())) {
                jdbc.update("""
                        IF NOT EXISTS (SELECT 1 FROM dbo.AsistenciaCita WHERE IdCita = ?)
                        INSERT INTO dbo.AsistenciaCita (IdCita, Asistio, Observacion, RegistradoPorIdUsuario)
                        VALUES (?, ?, 'Registro de demostración', ?)
                        """, citaId, citaId, "Completada".equals(s.estado()), adminId);
            }
        }
    }

    private void seedTasks(int adminId) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM dbo.Tarea WHERE Activo=1", Integer.class) >= 8) return;
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        String[][] tasks = {
                {"Confirmar asistencia del lunes", "Revisar lista de confirmadas", "En proceso", "1", "+1"},
                {"Actualizar disponibilidad docente", "Aula 203 · tarde", "Por iniciar", "2", "+2"},
                {"Enviar recordatorios de citas", "Correo a apoderados", "Por revisar", "1", "+3"},
                {"Revisar bloqueos de dirección", "Semana actual", "Completado", "3", "-3"},
                {"Preparar informe semanal", "Para dirección", "En proceso", "2", "+4"},
                {"Actualizar plano del colegio", "Nuevas aulas 205-206", "Por iniciar", "3", "+5"},
                {"Verificar registros de asistencia", "Citas de la semana", "Por revisar", "1", "+6"},
                {"Capacitación de docentes", "Uso del planificador", "Completado", "2", "-2"}
        };
        for (String[] t : tasks) {
            long offset = Long.parseLong(t[4]);
            LocalDate due = offset >= 0 ? today.plusDays(offset) : today.minusDays(-offset);
            jdbc.update("""
                    IF NOT EXISTS (SELECT 1 FROM dbo.Tarea WHERE Titulo = ?)
                    INSERT INTO dbo.Tarea
                        (Titulo, Descripcion, Estado, Prioridad, FechaVencimiento, CreadoPorIdUsuario, Activo)
                    VALUES (?,?,?,?,?,?,1)
                    """, t[0], t[0], t[1], t[2], Integer.parseInt(t[3]), due, adminId);
        }
    }

    private void seedBlocks(int adminId) {
        List<Integer> teachers = jdbc.queryForList(
                "SELECT TOP 3 IdDocente FROM dbo.Docente WHERE Activo=1 ORDER BY IdDocente", Integer.class);
        LocalDate friday = startOfWeek(LocalDate.now(SCHOOL_ZONE)).plusDays(4);
        for (int i = 0; i < teachers.size(); i++) {
            jdbc.update("""
                    IF NOT EXISTS (SELECT 1 FROM dbo.BloqueoDocente WHERE IdDocente=? AND Motivo=N'Reunión de departamento')
                    INSERT INTO dbo.BloqueoDocente (IdDocente, Inicio, Fin, Motivo, RegistradoPorIdUsuario)
                    VALUES (?, ?, ?, N'Reunión de departamento', ?)
                    """, teachers.get(i), teachers.get(i),
                    friday.atTime(16, 0), friday.atTime(17, 0), adminId);
        }
    }

    private static LocalDate startOfWeek(LocalDate date) {
        return date.with(DayOfWeek.MONDAY);
    }
}
