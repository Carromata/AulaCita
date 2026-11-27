package pe.edu.aulacita.espacios;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.aulacita.appointments.AppointmentException;
import pe.edu.aulacita.dashboard.CitaCardDto;
import pe.edu.aulacita.dashboard.EspacioEstadoDto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class Mapa2dService {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");
    private static final Set<String> ACTIVE_STATES = Set.of("Pendiente", "Confirmada");
    private static final Set<String> STAFF_ROLES = Set.of("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA");

    private final JdbcTemplate jdbc;

    public Mapa2dService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public MapaData map(LocalDate date, LocalTime time, boolean currentTime) {
        List<RoomRow> rooms = rooms(date);
        LocalDateTime point = date.atTime(time);
        List<RoomBookingRow> bookings = roomBookings(date);
        Set<Integer> blockedTeachers = new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT IdDocente FROM dbo.BloqueoDocente
                WHERE Inicio < ? AND Fin > ?
                """, Integer.class, point.plusMinutes(1), point));
        Map<Integer, RoomBookingRow> occupying = new HashMap<>();
        for (RoomBookingRow appointment : bookings) {
            if (appointment.roomId() != null
                    && ACTIVE_STATES.contains(appointment.status())
                    && !appointment.start().isAfter(time)
                    && appointment.end().isAfter(time)) {
                occupying.putIfAbsent(appointment.roomId(), appointment);
            }
        }
        List<EspacioEstadoDto> result = rooms.stream()
                .map(room -> {
                    boolean occupied = occupying.containsKey(room.id());
                    boolean unavailable = room.teacherId() != null && blockedTeachers.contains(room.teacherId());
                    String state = !room.active() || !"OPERATIVO".equals(room.operationalState())
                            ? ("OCUPADO".equals(room.operationalState()) && room.active()
                                ? "OCUPADO" : "NO_DISPONIBLE") : occupied
                            ? (currentTime && date.equals(LocalDate.now(SCHOOL_ZONE)) ? "OCUPADO" : "EN_CITA")
                            : unavailable ? "NO_DISPONIBLE" : "LIBRE";
                    return new EspacioEstadoDto(String.valueOf(room.id()), room.name(), room.floor(),
                            room.floorNumber(), room.pavilion(), room.posX(), room.posY(),
                            room.type(), room.capacity(),
                            room.teacherId() == null ? null : String.valueOf(room.teacherId()),
                            room.teacherName(), state);
                }).toList();
        return new MapaData(date, time, result);
    }

    public FichaEspacioDto space(String rawId, LocalDate date, String email, String role) {
        int id = parseId(rawId, "El identificador del espacio no es válido.");
        RoomRow room = rooms(date).stream()
                .filter(row -> row.id() == id)
                .findFirst()
                .orElseThrow(() -> new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el espacio."));
        LocalTime time = date.equals(LocalDate.now(SCHOOL_ZONE))
                ? LocalTime.now(SCHOOL_ZONE).withSecond(0).withNano(0) : LocalTime.NOON;
        EspacioEstadoDto state = map(date, time, date.equals(LocalDate.now(SCHOOL_ZONE)))
                .espacios().stream().filter(item -> item.id().equals(String.valueOf(id))).findFirst().orElseThrow();
        List<AppointmentRow> appointments = visibleAppointments(LocalDate.of(1900, 1, 1),
                        LocalDate.of(9999, 12, 31), email, role).stream()
                .filter(appointment -> appointment.roomId() != null && appointment.roomId() == id)
                .toList();
        List<ActividadCitaDto> today = appointments.stream().filter(item -> item.date().equals(date))
                .sorted(Comparator.comparing(AppointmentRow::start))
                .map(this::toActivity).toList();
        List<ActividadCitaDto> upcoming = appointments.stream().filter(item -> item.date().isAfter(date))
                .sorted(Comparator.comparing(AppointmentRow::date).thenComparing(AppointmentRow::start))
                .map(this::toActivity).toList();
        List<ActividadCitaDto> history = appointments.stream().filter(item -> item.date().isBefore(date))
                .sorted(Comparator.comparing(AppointmentRow::date).reversed().thenComparing(AppointmentRow::start))
                .map(this::toActivity).toList();
        return new FichaEspacioDto(String.valueOf(room.id()), room.name(), room.floor(), room.floorNumber(),
                room.pavilion(), room.type(), room.capacity(), state.estado(),
                room.teacherId() == null ? null : String.valueOf(room.teacherId()), room.teacherName(),
                today, upcoming, history, List.of());
    }

    public FichaDocenteDto teacher(String rawId, LocalDate date, String email, String role) {
        int id = parseId(rawId, "El identificador del docente no es válido.");
        TeacherRow teacher = jdbc.query("""
                SELECT d.IdDocente, CONCAT(u.Nombres, ' ', u.ApellidoPaterno) AS Nombre,
                       d.IdAula, a.Nombre AS Espacio, CAST(a.Capacidad AS int) AS Capacidad
                FROM dbo.Docente d
                JOIN dbo.Usuario u ON u.IdUsuario = d.IdUsuario
                LEFT JOIN dbo.Aula a ON a.IdAula = d.IdAula
                WHERE d.IdDocente = ? AND d.Activo = 1 AND u.Activo = 1
                """, rs -> rs.next() ? new TeacherRow(rs.getInt("IdDocente"), rs.getString("Nombre"),
                (Integer) rs.getObject("IdAula"), rs.getString("Espacio"),
                (Integer) rs.getObject("Capacidad")) : null, id);
        if (teacher == null) {
            throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el docente.");
        }
        if ("DOCENTE".equals(role) && !isOwnTeacher(id, email)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "Solo puede consultar su propia ficha.");
        }
        List<CitaCardDto> appointments = visibleAppointments(date, date, email, role).stream()
                .filter(appointment -> appointment.teacherId() == id)
                .sorted(Comparator.comparing(AppointmentRow::start))
                .map(appointment -> toCard(appointment, role)).toList();
        List<String> actions = appointments.stream().flatMap(appointment -> appointment.accionesPermitidas().stream())
                .distinct().toList();
        return new FichaDocenteDto(String.valueOf(id), teacher.name(),
                teacher.roomId() == null ? null : String.valueOf(teacher.roomId()), teacher.roomName(),
                teacher.capacity(), appointments, actions);
    }

    private List<RoomRow> rooms(LocalDate date) {
        return jdbc.query("""
                SELECT a.IdAula, a.Nombre, a.Piso, a.PisoNumero, a.Pabellon, a.PosX, a.PosY,
                       a.Tipo, CAST(a.Capacidad AS int) AS Capacidad,
                       a.EstadoOperativo, a.Activo, d.IdDocente,
                       NULLIF(LTRIM(RTRIM(CONCAT(u.Nombres, ' ', u.ApellidoPaterno))), '') AS Docente
                FROM dbo.Aula a
                OUTER APPLY (
                    SELECT TOP 1 d2.IdDocente, d2.IdUsuario
                    FROM dbo.Docente d2
                    WHERE d2.IdAula = a.IdAula AND d2.Activo = 1
                    ORDER BY (SELECT COUNT(*) FROM dbo.Cita c
                              WHERE c.IdDocente = d2.IdDocente AND c.Fecha = ? AND c.Activo = 1) DESC,
                             d2.IdDocente
                ) d
                LEFT JOIN dbo.Usuario u ON u.IdUsuario = d.IdUsuario AND u.Activo = 1
                ORDER BY a.PisoNumero, a.Pabellon, a.PosY, a.PosX, a.Nombre
                """, (rs, row) -> new RoomRow(rs.getInt("IdAula"), rs.getString("Nombre"),
                rs.getString("Piso"), rs.getInt("PisoNumero"), rs.getString("Pabellon"),
                (Integer) rs.getObject("PosX"), (Integer) rs.getObject("PosY"),
                rs.getString("Tipo"), (Integer) rs.getObject("Capacidad"),
                rs.getString("EstadoOperativo"), rs.getBoolean("Activo"),
                (Integer) rs.getObject("IdDocente"), rs.getString("Docente")), date);
    }

    private List<RoomBookingRow> roomBookings(LocalDate date) {
        return jdbc.query("""
                SELECT COALESCE(c.IdAula, d.IdAula) AS IdAula,
                       c.HoraInicio, c.HoraFin, ec.Nombre AS Estado
                FROM dbo.Cita c
                JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente = c.IdDocente
                WHERE c.Fecha = ? AND c.Activo = 1
                ORDER BY c.HoraInicio
                """, (rs, row) -> new RoomBookingRow((Integer) rs.getObject("IdAula"),
                rs.getObject("HoraInicio", LocalTime.class), rs.getObject("HoraFin", LocalTime.class),
                rs.getString("Estado")), date);
    }

    private List<AppointmentRow> visibleAppointments(LocalDate from, LocalDate to, String email, String role) {
        StringBuilder sql = new StringBuilder("""
                SELECT c.IdCita, c.CodigoCita, c.IdDocente,
                       CONCAT(ud.Nombres, ' ', ud.ApellidoPaterno) AS Docente,
                       CONCAT(e.Nombres, ' ', e.ApellidoPaterno,
                              COALESCE(' ' + e.ApellidoMaterno, '')) AS Estudiante,
                       CONCAT(ua.Nombres, ' ', ua.ApellidoPaterno) AS Apoderado,
                       COALESCE(c.IdAula, d.IdAula) AS IdAula, a.Nombre AS Espacio,
                       c.Fecha, c.HoraInicio, c.HoraFin, c.Modalidad, ec.Nombre AS Estado,
                       c.Motivo, c.VersionFila
                FROM dbo.Cita c
                JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                JOIN dbo.Estudiante e ON e.IdEstudiante = ea.IdEstudiante
                JOIN dbo.Apoderado ap ON ap.IdApoderado = ea.IdApoderado
                JOIN dbo.Usuario ua ON ua.IdUsuario = ap.IdUsuario
                JOIN dbo.Docente d ON d.IdDocente = c.IdDocente
                JOIN dbo.Usuario ud ON ud.IdUsuario = d.IdUsuario
                LEFT JOIN dbo.Aula a ON a.IdAula = COALESCE(c.IdAula, d.IdAula)
                WHERE c.Fecha >= ? AND c.Fecha <= ? AND c.Activo = 1
                """);
        List<Object> args = new ArrayList<>(List.of(from, to));
        appendVisibility(sql, args, email, role);
        sql.append(" ORDER BY c.Fecha DESC, c.HoraInicio");
        return jdbc.query(sql.toString(), (rs, row) -> row(rs), args.toArray());
    }

    private AppointmentRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AppointmentRow(rs.getInt("IdCita"), rs.getString("CodigoCita"),
                rs.getInt("IdDocente"), rs.getString("Docente"), rs.getString("Estudiante"),
                rs.getString("Apoderado"),
                (Integer) rs.getObject("IdAula"), rs.getString("Espacio"),
                rs.getObject("Fecha", LocalDate.class), rs.getObject("HoraInicio", LocalTime.class),
                rs.getObject("HoraFin", LocalTime.class), rs.getString("Modalidad"), rs.getString("Estado"),
                rs.getString("Motivo"), Base64.getEncoder().encodeToString(rs.getBytes("VersionFila")));
    }

    private void appendVisibility(StringBuilder sql, List<Object> args, String email, String role) {
        if ("DOCENTE".equals(role)) {
            sql.append("""
                     AND c.IdDocente = (SELECT d.IdDocente FROM dbo.Docente d
                         JOIN dbo.Usuario u ON u.IdUsuario = d.IdUsuario WHERE u.Correo = ?)
                    """);
            args.add(email);
        } else if ("APODERADO".equals(role)) {
            sql.append("""
                     AND EXISTS (SELECT 1 FROM dbo.EstudianteApoderado ea2
                         JOIN dbo.Apoderado ap ON ap.IdApoderado = ea2.IdApoderado
                         JOIN dbo.Usuario u ON u.IdUsuario = ap.IdUsuario
                         WHERE ea2.IdEstudianteApoderado = c.IdEstudianteApoderado
                           AND ea2.Activo = 1 AND ap.Activo = 1 AND u.Correo = ?)
                    """);
            args.add(email);
        } else if (!STAFF_ROLES.contains(role)) {
            sql.append(" AND 1 = 0");
        }
    }

    private CitaCardDto toCard(AppointmentRow appointment, String role) {
        List<String> actions = List.of();
        if (ACTIVE_STATES.contains(appointment.status())) {
            if (STAFF_ROLES.contains(role) || "DOCENTE".equals(role)) {
                actions = appointment.status().equals("Pendiente")
                        ? List.of("CONFIRMAR", "CANCELAR", "REPROGRAMAR", "DESPLAZAR")
                        : List.of("CANCELAR", "REPROGRAMAR", "DESPLAZAR", "REGISTRAR_ASISTENCIA");
            } else if ("APODERADO".equals(role)) {
                actions = List.of("CANCELAR", "REPROGRAMAR");
            }
        }
        return new CitaCardDto(String.valueOf(appointment.id()), appointment.code(),
                String.valueOf(appointment.teacherId()), appointment.teacher(), appointment.student(),
                appointment.roomId() == null ? null : String.valueOf(appointment.roomId()),
                appointment.room(), appointment.date(), appointment.start(), appointment.end(),
                appointment.modality(), appointment.status(), appointment.reason(), appointment.version(), actions);
    }

    private ActividadCitaDto toActivity(AppointmentRow appointment) {
        return new ActividadCitaDto(String.valueOf(appointment.id()), appointment.code(), appointment.date(),
                appointment.start(), appointment.end(), appointment.teacher(), appointment.guardian(),
                appointment.student(), appointment.status());
    }

    @Transactional
    public void saveLayout(List<MapaLayoutItem> items) {
        if (items == null || items.isEmpty() || items.size() > 500) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El plano no contiene una cantidad válida de espacios.");
        }
        Set<Integer> ids = new HashSet<>();
        for (MapaLayoutItem item : items) {
            if (item == null || item.id() <= 0 || item.piso() < 1 || item.piso() > 20
                    || item.posX() < 0 || item.posX() > 1000 || item.posY() < 0 || item.posY() > 1000
                    || item.pabellon() == null || item.pabellon().isBlank() || item.pabellon().trim().length() > 60
                    || !ids.add(item.id())) {
                throw new AppointmentException(HttpStatus.BAD_REQUEST, "El plano contiene una posición no válida.");
            }
        }
        for (MapaLayoutItem item : items) {
            int changed = jdbc.update("""
                    UPDATE dbo.Aula
                    SET PisoNumero = ?, Piso = CONCAT(N'Planta ', ?), Pabellon = ?, PosX = ?, PosY = ?
                    WHERE IdAula = ?
                    """, item.piso(), item.piso(), item.pabellon().trim(),
                    item.posX(), item.posY(), item.id());
            if (changed != 1) {
                throw new AppointmentException(HttpStatus.NOT_FOUND,
                        "Uno de los espacios del plano ya no está disponible. Actualiza el mapa.");
            }
        }
    }

    private boolean isOwnTeacher(int teacherId, String email) {
        Integer matches = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.Docente d
                JOIN dbo.Usuario u ON u.IdUsuario = d.IdUsuario
                WHERE d.IdDocente = ? AND u.Correo = ?
                """, Integer.class, teacherId, email);
        return matches != null && matches > 0;
    }

    private int parseId(String rawId, String message) {
        try {
            int id = Integer.parseInt(rawId);
            if (id <= 0) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException exception) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, message);
        }
    }

    private record RoomRow(int id, String name, String floor, int floorNumber, String pavilion,
                           Integer posX, Integer posY, String type, Integer capacity,
                           String operationalState, boolean active,
                           Integer teacherId, String teacherName) {
    }

    private record TeacherRow(int id, String name, Integer roomId, String roomName, Integer capacity) {
    }

    private record AppointmentRow(int id, String code, int teacherId, String teacher, String student, String guardian,
                                  Integer roomId, String room, LocalDate date, LocalTime start,
                                  LocalTime end, String modality, String status, String reason, String version) {
    }

    private record RoomBookingRow(Integer roomId, LocalTime start, LocalTime end, String status) {
    }
}
