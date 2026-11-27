package pe.edu.aulacita.followup;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.aulacita.appointments.AppointmentException;
import pe.edu.aulacita.followup.SeguimientoDtos.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class SeguimientoService {
    private static final Set<String> STAFF = Set.of("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA");
    private static final List<String> CANONICAL = List.of("PENDIENTE", "CONFIRMADA", "EN_ATENCION", "COMPLETADA");
    private final JdbcTemplate jdbc;

    public SeguimientoService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public SeguimientoData get(String email, String role, LocalDate from, LocalDate to) {
        if (!STAFF.contains(role) && !"DOCENTE".equals(role)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN,
                    "No tiene permiso para consultar el seguimiento.");
        }
        if (from.isAfter(to) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 366) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El rango de seguimiento no es válido.");
        }
        StringBuilder sql = new StringBuilder("""
                SELECT c.IdCita,c.CodigoCita,CONCAT(e.Nombres,' ',e.ApellidoPaterno) AS Estudiante,
                       CONCAT(ud.Nombres,' ',ud.ApellidoPaterno) AS Docente,c.Fecha,c.HoraInicio,c.HoraFin,
                       c.Modalidad,ec.Nombre AS Estado,c.VersionFila
                FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente=c.IdDocente JOIN dbo.Usuario ud ON ud.IdUsuario=d.IdUsuario
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado=c.IdEstudianteApoderado
                JOIN dbo.Estudiante e ON e.IdEstudiante=ea.IdEstudiante
                WHERE c.Activo=1 AND c.Fecha BETWEEN ? AND ?
                """);
        List<Object> args = new ArrayList<>(List.of(from, to));
        if ("DOCENTE".equals(role)) {
            sql.append(" AND d.IdUsuario=(SELECT IdUsuario FROM dbo.Usuario WHERE Correo=?)");
            args.add(email);
        } else if ("APODERADO".equals(role)) {
            sql.append("""
                 AND EXISTS (SELECT 1 FROM dbo.EstudianteApoderado ea2
                     JOIN dbo.Apoderado ap ON ap.IdApoderado=ea2.IdApoderado
                     JOIN dbo.Usuario au ON au.IdUsuario=ap.IdUsuario
                     WHERE ea2.IdEstudianteApoderado=c.IdEstudianteApoderado
                       AND ea2.Activo=1 AND au.Correo=?)
                """);
            args.add(email);
        }
        sql.append(" ORDER BY c.Fecha,c.HoraInicio");
        List<CitaSeguimiento> appointments = jdbc.query(sql.toString(),
                (rs, row) -> appointment(rs, role), args.toArray());
        List<Column> columns = List.of(
                column("PENDIENTE", "Pendiente", appointments),
                column("CONFIRMADA", "Confirmada", appointments),
                column("EN_ATENCION", "En atención", appointments),
                column("COMPLETADA", "Completada", appointments));
        List<CitaSeguimiento> terminal = appointments.stream()
                .filter(item -> item.estadoKanban() == null).toList();
        List<CasoDto> allCases = cases(email, role);
        int openCases = (int) allCases.stream().filter(item -> !"CERRADO".equals(item.estado())).count();
        return new SeguimientoData(columns, terminal, allCases, openCases);
    }

    public SeguimientoPage column(String email, String role, String status,
                                  LocalDate from, LocalDate to, int offset, int limit) {
        String normalized = status.toUpperCase(Locale.ROOT);
        if (!CANONICAL.contains(normalized)) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Columna de seguimiento no válida.");
        }
        List<CitaSeguimiento> items = get(email, role, from, to).columnas().stream()
                .filter(column -> column.codigo().equals(normalized)).findFirst()
                .orElseThrow(() -> new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró la columna."))
                .items();
        int end = Math.min(items.size(), offset + limit);
        List<CitaSeguimiento> page = offset >= items.size() ? List.of() : items.subList(offset, end);
        String next = end < items.size() ? String.valueOf(end) : null;
        return new SeguimientoPage(page, items.size(), next);
    }

    public List<CasoDto> cases(String email, String role) {
        String scope = caseScope(role);
        List<CasoDto> rows = jdbc.query("""
                SELECT c.IdCaso,c.IdEstudiante,s.Nombres,s.ApellidoPaterno,c.ResponsableIdUsuario,
                       CONCAT(r.Nombres,' ',r.ApellidoPaterno) AS Responsable,c.Titulo,c.Estado,c.FechaLimite,
                       c.VersionFila
                FROM dbo.CasoSeguimiento c
                JOIN dbo.Estudiante s ON s.IdEstudiante=c.IdEstudiante
                JOIN dbo.Usuario r ON r.IdUsuario=c.ResponsableIdUsuario
                WHERE c.Activo=1
                """ + scope + " ORDER BY CASE WHEN c.FechaLimite IS NULL THEN 1 ELSE 0 END,c.FechaLimite",
                (rs, row) -> caseDto(rs, role), scopeArgs(role, email));
        return withAppointmentIds(rows);
    }

    public List<EstudianteOption> students(String email, String role) {
        requireCaseManager(role);
        if (STAFF.contains(role)) {
            return jdbc.query("""
                    SELECT IdEstudiante,CONCAT(Nombres,' ',ApellidoPaterno) AS Nombre
                    FROM dbo.Estudiante WHERE Activo=1 ORDER BY Nombre
                    """, (rs, row) -> new EstudianteOption(rs.getInt("IdEstudiante"), rs.getString("Nombre")));
        }
        return jdbc.query("""
                SELECT DISTINCT e.IdEstudiante,CONCAT(e.Nombres,' ',e.ApellidoPaterno) AS Nombre
                FROM dbo.Estudiante e JOIN dbo.EstudianteApoderado ea ON ea.IdEstudiante=e.IdEstudiante
                JOIN dbo.Cita c ON c.IdEstudianteApoderado=ea.IdEstudianteApoderado
                JOIN dbo.Docente d ON d.IdDocente=c.IdDocente
                JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                WHERE e.Activo=1 AND u.Correo=? ORDER BY Nombre
                """, (rs, row) -> new EstudianteOption(rs.getInt("IdEstudiante"), rs.getString("Nombre")), email);
    }

    @Transactional
    public CasoDto createCase(String email, String role, CasoInput input) {
        int actor = userId(email);
        requireCaseManager(role);
        requireStudentScope(input.estudianteId(), email, role);
        int responsible = actor;
        if (input.responsableId() != null) {
            if (!STAFF.contains(role)) throw new AppointmentException(HttpStatus.FORBIDDEN,
                    "Solo el personal puede asignar responsables.");
            responsible = input.responsableId();
        }
        Integer activeResponsible = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dbo.Usuario WHERE IdUsuario=? AND Activo=1",
                Integer.class, responsible);
        if (activeResponsible == null || activeResponsible == 0) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El responsable indicado no está activo.");
        }
        Integer id = jdbc.queryForObject("""
                INSERT INTO dbo.CasoSeguimiento (IdEstudiante,ResponsableIdUsuario,Titulo,FechaLimite)
                OUTPUT INSERTED.IdCaso VALUES (?,?,?,?)
                """, Integer.class, input.estudianteId(), responsible, input.titulo().trim(), input.fechaLimite());
        replaceAppointmentLinks(id, input.estudianteId(), input.citaIds());
        return requireCase(id, email, role);
    }

    @Transactional
    public CasoDto updateCase(int id, String email, String role, CasoInput input) {
        CasoDto current = requireCase(id, email, role);
        requireCaseManager(role);
        if ("CERRADO".equals(current.estado())) throw conflict("No se puede editar un caso cerrado.");
        verifyVersion(input.version(), current.version());
        int responsible = Integer.parseInt(current.responsableId());
        if (input.responsableId() != null) {
            if (!STAFF.contains(role)) throw new AppointmentException(HttpStatus.FORBIDDEN,
                    "Solo el personal puede reasignar un caso.");
            Integer activeUser = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM dbo.Usuario WHERE IdUsuario=? AND Activo=1",
                    Integer.class, input.responsableId());
            if (activeUser == null || activeUser == 0) {
                throw new AppointmentException(HttpStatus.BAD_REQUEST, "El responsable indicado no está activo.");
            }
            responsible = input.responsableId();
        }
        int changed = jdbc.update("""
                UPDATE dbo.CasoSeguimiento
                SET Titulo=?,FechaLimite=?,ResponsableIdUsuario=?,Estado='EN_SEGUIMIENTO'
                WHERE IdCaso=? AND Activo=1 AND VersionFila=?
                """, input.titulo().trim(), input.fechaLimite(), responsible, id, decode(input.version()));
        if (changed != 1) throw conflict("El caso cambió; actualice la vista.");
        if (input.citaIds() != null) replaceAppointmentLinks(id, current.estudianteId(), input.citaIds());
        return requireCase(id, email, role);
    }

    public List<NotaDto> notes(int caseId, String email, String role) {
        requireCase(caseId, email, role);
        return jdbc.query("""
                SELECT n.IdNota,n.IdCaso,n.Texto,n.Visibilidad,
                       CONCAT(u.Nombres,' ',u.ApellidoPaterno) AS Autor,n.FechaRegistro
                FROM dbo.NotaCasoSeguimiento n JOIN dbo.Usuario u ON u.IdUsuario=n.AutorIdUsuario
                WHERE n.IdCaso=? AND (? = 'ADMINISTRADOR' OR ? = 'SUPERADMINISTRADOR'
                    OR ? = 'SECRETARIA' OR ? = 'DIRECTOR' OR n.Visibilidad='RESPONSABLES')
                ORDER BY n.FechaRegistro
                """, (rs, row) -> note(rs), caseId, role, role, role, role);
    }

    public CasoDto caseDetail(int id, String email, String role) {
        return withAppointmentIds(List.of(requireCase(id, email, role))).get(0);
    }

    @Transactional
    public NotaDto addNote(int caseId, String email, String role, NotaInput input) {
        requireCase(caseId, email, role);
        String visibility = input.visibilidad().toUpperCase(Locale.ROOT);
        if (!Set.of("RESPONSABLES", "DIRECCION").contains(visibility)) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Visibilidad de nota no válida.");
        }
        if ("DIRECCION".equals(visibility) && !STAFF.contains(role)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "Solo Dirección puede crear notas de Dirección.");
        }
        Integer id = jdbc.queryForObject("""
                INSERT INTO dbo.NotaCasoSeguimiento (IdCaso,Texto,Visibilidad,AutorIdUsuario)
                OUTPUT INSERTED.IdNota VALUES (?,?,?,?)
                """, Integer.class, caseId, input.texto().trim(), visibility, userId(email));
        return jdbc.query("""
                SELECT n.IdNota,n.IdCaso,n.Texto,n.Visibilidad,
                       CONCAT(u.Nombres,' ',u.ApellidoPaterno) AS Autor,n.FechaRegistro
                FROM dbo.NotaCasoSeguimiento n JOIN dbo.Usuario u ON u.IdUsuario=n.AutorIdUsuario
                WHERE n.IdNota=?
                """, rs -> { rs.next(); return note(rs); }, id);
    }

    @Transactional
    public CierreDto closeCase(int id, String email, String role, CierreInput request) {
        CasoDto current = requireCase(id, email, role);
        requireCaseManager(role);
        if ("CERRADO".equals(current.estado())) throw conflict("El caso ya está cerrado.");
        verifyVersion(request.version(), current.version());
        int changed = jdbc.update("""
                UPDATE dbo.CasoSeguimiento SET Estado='CERRADO'
                WHERE IdCaso=? AND Activo=1 AND VersionFila=?
                """, id, decode(request.version()));
        if (changed != 1) throw conflict("El caso cambió; actualice la vista.");
        jdbc.update("""
                INSERT INTO dbo.NotaCasoSeguimiento (IdCaso,Texto,Visibilidad,AutorIdUsuario)
                VALUES (?,?,'RESPONSABLES',?)
                """, id, request.motivo().trim(), userId(email));
        String version = jdbc.queryForObject("SELECT VersionFila FROM dbo.CasoSeguimiento WHERE IdCaso=?",
                (rs, row) -> Base64.getEncoder().encodeToString(rs.getBytes(1)), id);
        return new CierreDto(String.valueOf(id), "CERRADO", version);
    }

    private Column column(String code, String title, List<CitaSeguimiento> appointments) {
        List<CitaSeguimiento> items = appointments.stream()
                .filter(item -> code.equals(item.estadoKanban())).toList();
        return new Column(code, title, items.size(), items, null);
    }

    private CitaSeguimiento appointment(ResultSet rs, String role) throws SQLException {
        String status = rs.getString("Estado");
        String canonical = switch (status) {
            case "Pendiente" -> "PENDIENTE";
            case "Confirmada" -> "CONFIRMADA";
            case "En atención" -> "EN_ATENCION";
            case "Completada" -> "COMPLETADA";
            default -> null;
        };
        return new CitaSeguimiento(String.valueOf(rs.getInt("IdCita")), rs.getString("CodigoCita"),
                rs.getString("Estudiante"), rs.getString("Docente"),
                rs.getObject("Fecha", LocalDate.class), rs.getObject("HoraInicio", java.time.LocalTime.class),
                rs.getObject("HoraFin", java.time.LocalTime.class), rs.getString("Modalidad"), status, canonical,
                Base64.getEncoder().encodeToString(rs.getBytes("VersionFila")),
                STAFF.contains(role) || "DOCENTE".equals(role));
    }

    private CasoDto requireCase(int id, String email, String role) {
        List<CasoDto> rows = jdbc.query("""
                SELECT c.IdCaso,c.IdEstudiante,s.Nombres,s.ApellidoPaterno,c.ResponsableIdUsuario,
                       CONCAT(r.Nombres,' ',r.ApellidoPaterno) AS Responsable,c.Titulo,c.Estado,c.FechaLimite,
                       c.VersionFila
                FROM dbo.CasoSeguimiento c JOIN dbo.Estudiante s ON s.IdEstudiante=c.IdEstudiante
                JOIN dbo.Usuario r ON r.IdUsuario=c.ResponsableIdUsuario
                WHERE c.IdCaso=? AND c.Activo=1
                """ + caseScope(role), (rs, row) -> caseDto(rs, role), scopeArgsWithId(id, role, email));
        if (rows.isEmpty()) throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el caso.");
        return rows.get(0);
    }

    private CasoDto caseDto(ResultSet rs, String role) throws SQLException {
        int id = rs.getInt("IdCaso");
        return new CasoDto(String.valueOf(id), rs.getInt("IdEstudiante"),
                (rs.getString("Nombres") + " " + rs.getString("ApellidoPaterno")).trim(),
                String.valueOf(rs.getInt("ResponsableIdUsuario")), rs.getString("Responsable"),
                rs.getString("Titulo"), rs.getString("Estado"),
                rs.getObject("FechaLimite", LocalDate.class), List.of(),
                Base64.getEncoder().encodeToString(rs.getBytes("VersionFila")),
                STAFF.contains(role) || "DOCENTE".equals(role)
                        ? List.of("ACTUALIZAR", "AGREGAR_NOTA", "CERRAR") : List.of("AGREGAR_NOTA"));
    }

    private List<CasoDto> withAppointmentIds(List<CasoDto> cases) {
        if (cases.isEmpty()) return cases;
        List<CasoDto> result = new ArrayList<>(cases.size());
        for (CasoDto item : cases) {
            List<String> appointmentIds = jdbc.queryForList(
                    "SELECT CONVERT(varchar(20),IdCita) FROM dbo.CasoSeguimientoCita WHERE IdCaso=?",
                    String.class, Integer.parseInt(item.id()));
            result.add(new CasoDto(item.id(), item.estudianteId(), item.estudiante(), item.responsableId(),
                    item.responsable(), item.titulo(), item.estado(), item.fechaLimite(), appointmentIds,
                    item.version(), item.accionesPermitidas()));
        }
        return result;
    }

    private NotaDto note(ResultSet rs) throws SQLException {
        return new NotaDto(String.valueOf(rs.getInt("IdNota")), String.valueOf(rs.getInt("IdCaso")),
                rs.getString("Texto"), rs.getString("Visibilidad"), rs.getString("Autor"),
                rs.getObject("FechaRegistro", java.time.LocalDateTime.class).toString());
    }

    private String caseScope(String role) {
        if (STAFF.contains(role)) return "";
        if ("DOCENTE".equals(role)) return """
                 AND (c.ResponsableIdUsuario=(SELECT IdUsuario FROM dbo.Usuario WHERE Correo=?)
                      OR EXISTS (SELECT 1 FROM dbo.CasoSeguimientoCita cc
                          JOIN dbo.Cita cita ON cita.IdCita=cc.IdCita
                          JOIN dbo.Docente d ON d.IdDocente=cita.IdDocente
                          WHERE cc.IdCaso=c.IdCaso
                            AND d.IdUsuario=(SELECT IdUsuario FROM dbo.Usuario WHERE Correo=?)))
                """;
        throw new AppointmentException(HttpStatus.FORBIDDEN, "No tiene permiso para ver casos.");
    }

    private Object[] scopeArgs(String role, String email) {
        if (STAFF.contains(role)) return new Object[0];
        if ("DOCENTE".equals(role)) return new Object[]{email, email};
        return new Object[]{email};
    }

    private Object[] scopeArgsWithId(int id, String role, String email) {
        if (STAFF.contains(role)) return new Object[]{id};
        if ("DOCENTE".equals(role)) return new Object[]{id, email, email};
        return new Object[]{id, email};
    }

    private void requireStudentScope(int studentId, String email, String role) {
        Integer allowed;
        if (STAFF.contains(role)) {
            allowed = jdbc.queryForObject("SELECT COUNT(*) FROM dbo.Estudiante WHERE IdEstudiante=? AND Activo=1",
                    Integer.class, studentId);
        } else if ("DOCENTE".equals(role)) {
            allowed = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM dbo.Estudiante e JOIN dbo.EstudianteApoderado ea ON ea.IdEstudiante=e.IdEstudiante
                    JOIN dbo.Cita c ON c.IdEstudianteApoderado=ea.IdEstudianteApoderado
                    JOIN dbo.Docente d ON d.IdDocente=c.IdDocente JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                    WHERE e.IdEstudiante=? AND e.Activo=1 AND u.Correo=?
                    """, Integer.class, studentId, email);
        } else {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "No tiene permiso para crear casos.");
        }
        if (allowed == null || allowed == 0) throw new AppointmentException(HttpStatus.NOT_FOUND,
                "No se encontró un estudiante accesible.");
    }

    private void replaceAppointmentLinks(int caseId, int studentId, List<String> appointmentIds) {
        List<Integer> ids = appointmentIds == null ? List.of() : appointmentIds.stream().map(this::parseId).distinct().toList();
        if (appointmentIds != null && ids.size() != appointmentIds.size()) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "No se pueden repetir citas vinculadas.");
        }
        for (int appointmentId : ids) {
            Integer matches = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM dbo.Cita c
                    JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado=c.IdEstudianteApoderado
                    WHERE c.IdCita=? AND ea.IdEstudiante=? AND c.Activo=1
                    """, Integer.class, appointmentId, studentId);
            if (matches == null || matches == 0) {
                throw new AppointmentException(HttpStatus.BAD_REQUEST,
                        "La cita vinculada no corresponde al estudiante del caso.");
            }
        }
        jdbc.update("DELETE FROM dbo.CasoSeguimientoCita WHERE IdCaso=?", caseId);
        for (int appointmentId : ids) {
            jdbc.update("INSERT INTO dbo.CasoSeguimientoCita (IdCaso,IdCita) VALUES (?,?)", caseId, appointmentId);
        }
    }

    private void requireCaseManager(String role) {
        if (!STAFF.contains(role) && !"DOCENTE".equals(role)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "No tiene permiso para gestionar casos.");
        }
    }

    private int userId(String email) {
        Integer id = jdbc.query("SELECT IdUsuario FROM dbo.Usuario WHERE Correo=? AND Activo=1",
                rs -> rs.next() ? rs.getInt(1) : null, email);
        if (id == null) throw new AppointmentException(HttpStatus.FORBIDDEN, "La cuenta no está disponible.");
        return id;
    }

    private int parseId(String raw) {
        try {
            int id = Integer.parseInt(raw);
            if (id > 0) return id;
        } catch (NumberFormatException ignored) {
            // Return a client-facing validation error below.
        }
        throw new AppointmentException(HttpStatus.BAD_REQUEST, "Identificador de cita no válido.");
    }

    private void verifyVersion(String input, String current) {
        if (input == null || !java.security.MessageDigest.isEqual(decode(input), decode(current))) {
            throw conflict("El caso cambió; actualice la vista.");
        }
    }

    private byte[] decode(String value) {
        try {
            byte[] data = Base64.getDecoder().decode(value.replace("\"", ""));
            if (data.length == 8) return data;
        } catch (IllegalArgumentException ignored) {
            // Return a client-facing validation error below.
        }
        throw new AppointmentException(HttpStatus.BAD_REQUEST, "La versión del caso no es válida.");
    }

    private AppointmentException conflict(String message) {
        return new AppointmentException(HttpStatus.CONFLICT, message);
    }
}
