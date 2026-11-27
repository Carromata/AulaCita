package pe.edu.aulacita.calendar;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.aulacita.appointments.AppointmentException;
import pe.edu.aulacita.calendar.CalendarioDtos.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class CalendarioService {
    private static final Set<String> STAFF = Set.of("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA");
    private static final Set<String> VISIBILITIES = Set.of("INSTITUCIONAL", "EQUIPO", "PRIVADO");
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");
    private final JdbcTemplate jdbc;

    public CalendarioService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public CalendarioData get(LocalDate from, LocalDate to, String modality, String status,
                              Integer teacherId, String email, String role) {
        requireCalendarViewer(role);
        if (from.isAfter(to) || Duration.between(from.atStartOfDay(), to.plusDays(1).atStartOfDay()).toDays() > 366) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El rango del calendario no es válido.");
        }
        StringBuilder sql = new StringBuilder("""
                SELECT c.IdCita,c.CodigoCita,c.IdDocente,CONCAT(ud.Nombres,' ',ud.ApellidoPaterno) AS Docente,
                       CONCAT(e.Nombres,' ',e.ApellidoPaterno) AS Estudiante,c.Fecha,c.HoraInicio,c.HoraFin,
                       c.Modalidad,ec.Nombre AS Estado
                FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente=c.IdDocente
                JOIN dbo.Usuario ud ON ud.IdUsuario=d.IdUsuario
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado=c.IdEstudianteApoderado
                JOIN dbo.Estudiante e ON e.IdEstudiante=ea.IdEstudiante
                WHERE c.Activo=1 AND c.Fecha BETWEEN ? AND ?
                """);
        List<Object> args = new ArrayList<>(List.of(from, to));
        if (modality != null && !modality.isBlank() && !"TODAS".equalsIgnoreCase(modality)) {
            sql.append(" AND c.Modalidad=?");
            args.add(modality.toUpperCase(Locale.ROOT));
        }
        if (status != null && !status.isBlank() && !"TODOS".equalsIgnoreCase(status)) {
            sql.append(" AND ec.Nombre=?");
            args.add(status);
        }
        if (teacherId != null) {
            sql.append(" AND c.IdDocente=?");
            args.add(teacherId);
        }
        if ("DOCENTE".equals(role)) {
            sql.append(" AND d.IdUsuario=(SELECT IdUsuario FROM dbo.Usuario WHERE Correo=?)");
            args.add(email);
        } else if ("APODERADO".equals(role)) {
            sql.append("""
                 AND EXISTS (SELECT 1 FROM dbo.EstudianteApoderado ea2
                     JOIN dbo.Apoderado ap ON ap.IdApoderado=ea2.IdApoderado
                     JOIN dbo.Usuario au ON au.IdUsuario=ap.IdUsuario
                     WHERE ea2.IdEstudianteApoderado=c.IdEstudianteApoderado
                       AND ea2.Activo=1 AND ap.Activo=1 AND au.Correo=?)
                """);
            args.add(email);
        }
        sql.append(" ORDER BY c.Fecha,c.HoraInicio");
        List<CitaCalendario> appointments = jdbc.query(sql.toString(), (rs, row) ->
                new CitaCalendario(String.valueOf(rs.getInt("IdCita")), rs.getString("CodigoCita"),
                        String.valueOf(rs.getInt("IdDocente")), rs.getString("Docente"), rs.getString("Estudiante"),
                        rs.getObject("Fecha", LocalDate.class), rs.getObject("HoraInicio", java.time.LocalTime.class),
                        rs.getObject("HoraFin", java.time.LocalTime.class), rs.getString("Modalidad"),
                        rs.getString("Estado")), args.toArray());
        List<EventoDto> events = listEvents(from, to, email, role);
        List<PlazoSeguimiento> deadlines = listDeadlines(from, to, email, role);
        List<CalendarioItem> items = calendarItems(appointments, events, deadlines);
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        List<CalendarioItem> todayItems = !today.isBefore(from) && !today.isAfter(to)
                ? items.stream().filter(item -> item.inicio().substring(0, 10).equals(today.toString())).toList()
                : get(today, today, modality, status, teacherId, email, role).items();
        List<CalendarioItem> upcoming = listDeadlines(today, today.plusDays(90), email, role).stream()
                .map(this::deadlineItem).toList();
        return new CalendarioData(from, to, appointments, events, deadlines, items, todayItems, upcoming);
    }

    private List<CalendarioItem> calendarItems(List<CitaCalendario> appointments, List<EventoDto> events,
                                               List<PlazoSeguimiento> deadlines) {
        List<CalendarioItem> items = new ArrayList<>();
        for (CitaCalendario appointment : appointments) {
            OffsetDateTime start = appointment.fecha().atTime(appointment.horaInicio())
                    .atZone(SCHOOL_ZONE).toOffsetDateTime();
            OffsetDateTime end = appointment.fecha().atTime(appointment.horaFin())
                    .atZone(SCHOOL_ZONE).toOffsetDateTime();
            items.add(new CalendarioItem(appointment.id(), "CITA",
                    appointment.estudiante() + " · " + appointment.docente(), start.toString(), end.toString(),
                    false, appointment.id(), appointment.estado(), List.of("VER")));
        }
        for (EventoDto event : events) {
            items.add(new CalendarioItem(event.id(), "EVENTO", event.titulo(), event.inicio().toString(),
                    event.fin().toString(), event.todoElDia(), null, event.visibilidad(), event.accionesPermitidas()));
        }
        for (PlazoSeguimiento deadline : deadlines) {
            items.add(deadlineItem(deadline));
        }
        items.sort(java.util.Comparator.comparing(CalendarioItem::inicio));
        return items;
    }

    private CalendarioItem deadlineItem(PlazoSeguimiento deadline) {
        OffsetDateTime start = deadline.fechaLimite().atStartOfDay(SCHOOL_ZONE).toOffsetDateTime();
        return new CalendarioItem(deadline.id(), "PLAZO", deadline.titulo(), start.toString(), null,
                true, null, deadline.estado(), List.of("VER"));
    }

    public List<DocenteOption> teachers(String email, String role) {
        requireCalendarViewer(role);
        String scope = "";
        List<Object> args = new ArrayList<>();
        if ("DOCENTE".equals(role)) {
            scope = " AND u.Correo=?";
            args.add(email);
        } else if ("APODERADO".equals(role)) {
            scope = """
                     AND EXISTS (SELECT 1 FROM dbo.Cita c
                         JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado=c.IdEstudianteApoderado
                         JOIN dbo.Apoderado ap ON ap.IdApoderado=ea.IdApoderado
                         JOIN dbo.Usuario guardian ON guardian.IdUsuario=ap.IdUsuario
                         WHERE c.IdDocente=d.IdDocente AND c.Activo=1 AND ea.Activo=1
                           AND ap.Activo=1 AND guardian.Correo=?)
                    """;
            args.add(email);
        }
        return jdbc.query("""
                SELECT d.IdDocente,CONCAT(u.Nombres,' ',u.ApellidoPaterno) AS Nombre
                FROM dbo.Docente d JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                WHERE d.Activo=1 AND u.Activo=1
                """ + scope + " ORDER BY Nombre",
                (rs, row) -> new DocenteOption(rs.getInt("IdDocente"), rs.getString("Nombre")), args.toArray());
    }

    @Transactional
    public EventoDto create(String email, String role, EventoInput input) {
        requireEventManager(role);
        validate(input);
        int owner = userId(email);
        Integer id = jdbc.queryForObject("""
                INSERT INTO dbo.EventoCalendario
                    (Titulo,Descripcion,Inicio,Fin,TodoElDia,Visibilidad,CreadoPorIdUsuario)
                OUTPUT INSERTED.IdEvento VALUES (?,?,?,?,?,?,?)
                """, Integer.class, input.titulo().trim(), blankToNull(input.descripcion()),
                input.inicio(), input.fin(), input.todoElDia(), input.visibilidad().toUpperCase(Locale.ROOT), owner);
        return eventById(id, email, role);
    }

    @Transactional
    public EventoDto update(String email, String role, int id, EventoInput input) {
        requireEventManager(role);
        validate(input);
        EventoDto current = eventById(id, email, role);
        verifyVersion(input.version(), current.version());
        byte[] version = decode(input.version());
        int changed = jdbc.update("""
                UPDATE dbo.EventoCalendario
                SET Titulo=?,Descripcion=?,Inicio=?,Fin=?,TodoElDia=?,Visibilidad=?
                WHERE IdEvento=? AND Activo=1 AND VersionFila=?
                """, input.titulo().trim(), blankToNull(input.descripcion()), input.inicio(), input.fin(),
                input.todoElDia(), input.visibilidad().toUpperCase(Locale.ROOT), id, version);
        if (changed != 1) throw conflict("El evento cambió; actualice el calendario.");
        return eventById(id, email, role);
    }

    @Transactional
    public void delete(String email, String role, int id, String ifMatch) {
        requireEventManager(role);
        EventoDto current = eventById(id, email, role);
        verifyVersion(ifMatch, current.version());
        int changed = jdbc.update("""
                UPDATE dbo.EventoCalendario SET Activo=0
                WHERE IdEvento=? AND Activo=1 AND VersionFila=?
                """, id, decode(ifMatch));
        if (changed != 1) throw conflict("El evento cambió; actualice el calendario.");
    }

    private List<EventoDto> listEvents(LocalDate from, LocalDate to, String email, String role) {
        String visibility = STAFF.contains(role)
                ? " AND (Visibilidad <> 'PRIVADO' OR CreadoPorIdUsuario=(SELECT IdUsuario FROM dbo.Usuario WHERE Correo=?))"
                : " AND (Visibilidad='INSTITUCIONAL' OR (Visibilidad='EQUIPO' AND ? IN ('DOCENTE','DIRECTOR')))";
        Object scopeValue = STAFF.contains(role) ? email : role;
        return jdbc.query("""
                SELECT IdEvento,Titulo,Descripcion,Inicio,Fin,TodoElDia,Visibilidad,VersionFila,
                       CreadoPorIdUsuario
                FROM dbo.EventoCalendario
                WHERE Activo=1 AND Inicio < ? AND Fin > ?
                """ + visibility + " ORDER BY Inicio",
                (rs, row) -> toEvent(rs, email), toDateEnd(to),
                from.atStartOfDay(SCHOOL_ZONE).toOffsetDateTime(),
                scopeValue);
    }

    private List<PlazoSeguimiento> listDeadlines(LocalDate from, LocalDate to, String email, String role) {
        String scope = "";
        List<Object> args = new ArrayList<>(List.of(from, to));
        if ("DOCENTE".equals(role)) {
            scope = """
                 AND EXISTS (SELECT 1 FROM dbo.EstudianteApoderado ea
                     JOIN dbo.Cita c ON c.IdEstudianteApoderado=ea.IdEstudianteApoderado
                     JOIN dbo.Docente d ON d.IdDocente=c.IdDocente
                     JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                     WHERE ea.IdEstudiante=s.IdEstudiante AND u.Correo=?)
                """;
            args.add(email);
        } else if ("APODERADO".equals(role)) {
            scope = """
                 AND EXISTS (SELECT 1 FROM dbo.EstudianteApoderado ea
                     JOIN dbo.Apoderado ap ON ap.IdApoderado=ea.IdApoderado
                     JOIN dbo.Usuario u ON u.IdUsuario=ap.IdUsuario
                     WHERE ea.IdEstudiante=s.IdEstudiante AND ea.Activo=1 AND u.Correo=?)
                """;
            args.add(email);
        }
        return jdbc.query("""
                SELECT c.IdCaso,c.Titulo,CONCAT(s.Nombres,' ',s.ApellidoPaterno) AS Estudiante,
                       c.FechaLimite,c.Estado
                FROM dbo.CasoSeguimiento c JOIN dbo.Estudiante s ON s.IdEstudiante=c.IdEstudiante
                WHERE c.Activo=1 AND c.FechaLimite BETWEEN ? AND ?
                """ + scope + " ORDER BY c.FechaLimite",
                (rs, row) -> new PlazoSeguimiento(String.valueOf(rs.getInt("IdCaso")),
                        rs.getString("Titulo"), rs.getString("Estudiante"),
                        rs.getObject("FechaLimite", LocalDate.class), rs.getString("Estado")), args.toArray());
    }

    private EventoDto eventById(int id, String email, String role) {
        List<EventoDto> events = jdbc.query("""
                SELECT IdEvento,Titulo,Descripcion,Inicio,Fin,TodoElDia,Visibilidad,VersionFila,
                       CreadoPorIdUsuario
                FROM dbo.EventoCalendario WHERE IdEvento=? AND Activo=1
                """, (rs, row) -> toEvent(rs, email), id);
        if (events.isEmpty()) throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el evento.");
        EventoDto event = events.get(0);
        Integer owner = jdbc.queryForObject("SELECT CreadoPorIdUsuario FROM dbo.EventoCalendario WHERE IdEvento=?",
                Integer.class, id);
        boolean visible = switch (event.visibilidad()) {
            case "INSTITUCIONAL" -> true;
            case "EQUIPO" -> STAFF.contains(role) || "DOCENTE".equals(role) || "DIRECTOR".equals(role);
            case "PRIVADO" -> owner.equals(userId(email));
            default -> false;
        };
        if (!visible) {
            throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el evento.");
        }
        return event;
    }

    private EventoDto toEvent(ResultSet rs, String email) throws SQLException {
        return new EventoDto(String.valueOf(rs.getInt("IdEvento")), rs.getString("Titulo"),
                rs.getString("Descripcion"), rs.getObject("Inicio", OffsetDateTime.class),
                rs.getObject("Fin", OffsetDateTime.class), rs.getBoolean("TodoElDia"),
                rs.getString("Visibilidad"), Base64.getEncoder().encodeToString(rs.getBytes("VersionFila")),
                List.of("ACTUALIZAR", "ELIMINAR"));
    }

    private void validate(EventoInput input) {
        if (!input.inicio().isBefore(input.fin())) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El fin debe ser posterior al inicio.");
        }
        if (input.fin().isAfter(input.inicio().plusDays(31))) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Un evento no puede superar 31 días.");
        }
        if (!VISIBILITIES.contains(input.visibilidad().toUpperCase(Locale.ROOT))) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Visibilidad de evento no válida.");
        }
    }

    private void requireEventManager(String role) {
        if (!STAFF.contains(role)) throw new AppointmentException(HttpStatus.FORBIDDEN,
                "Solo personal autorizado puede gestionar eventos institucionales.");
    }

    private void requireCalendarViewer(String role) {
        if (!STAFF.contains(role) && !"DOCENTE".equals(role) && !"APODERADO".equals(role)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN,
                    "No tiene permiso para consultar el calendario.");
        }
    }

    private int userId(String email) {
        Integer id = jdbc.query("SELECT IdUsuario FROM dbo.Usuario WHERE Correo=? AND Activo=1",
                rs -> rs.next() ? rs.getInt(1) : null, email);
        if (id == null) throw new AppointmentException(HttpStatus.FORBIDDEN, "La cuenta no está disponible.");
        return id;
    }

    private void verifyVersion(String expected, String current) {
        if (expected == null || !java.security.MessageDigest.isEqual(decode(expected), decode(current))) {
            throw conflict("El evento cambió; actualice el calendario.");
        }
    }

    private byte[] decode(String value) {
        try {
            String normalized = value.replace("\"", "");
            byte[] decoded = Base64.getDecoder().decode(normalized);
            if (decoded.length != 8) throw new IllegalArgumentException();
            return decoded;
        } catch (IllegalArgumentException ex) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "La versión del evento no es válida.");
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private OffsetDateTime toDateEnd(LocalDate date) {
        return date.plusDays(1).atStartOfDay(SCHOOL_ZONE).toOffsetDateTime();
    }

    private AppointmentException conflict(String message) {
        return new AppointmentException(HttpStatus.CONFLICT, message);
    }
}
