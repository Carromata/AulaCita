package pe.edu.aulacita.dashboard;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import pe.edu.aulacita.appointments.AppointmentException;
import pe.edu.aulacita.espacios.MapaData;
import pe.edu.aulacita.espacios.Mapa2dService;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static pe.edu.aulacita.dashboard.ResumenRestController.OcultarCitaResponse;
import static pe.edu.aulacita.dashboard.ResumenRestController.PosponerCitaRequest;

@Service
public class ResumenService {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");
    private static final LocalTime DAY_START = LocalTime.of(8, 0);
    private static final LocalTime DAY_END = LocalTime.of(19, 0);
    private static final Set<String> ACTIVE_STATES = Set.of("Pendiente", "Confirmada");
    private static final Set<String> STAFF_ROLES = Set.of("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA");

    private final JdbcTemplate jdbc;
    private final Map<String, OffsetDateTime> postponed = new ConcurrentHashMap<>();

    public ResumenService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ResumenData get(LocalDate date, String email, String role, Mapa2dService mapService) {
        List<AppointmentRow> appointments = appointments(date, email, role);
        LocalDateTime now = LocalDateTime.now(SCHOOL_ZONE);
        LocalTime mapTime = now.toLocalTime().withSecond(0).withNano(0);
        MapaData map = STAFF_ROLES.contains(role)
                ? mapService.map(date, mapTime, date.equals(LocalDate.now(SCHOOL_ZONE)))
                : new MapaData(date, mapTime, List.of());
        List<AppointmentRow> timeline = appointments.stream()
                .filter(row -> row.start().isBefore(DAY_END) && row.end().isAfter(DAY_START))
                .sorted(Comparator.comparing(AppointmentRow::start))
                .toList();
        AppointmentRow next = appointments.stream()
                .filter(row -> ACTIVE_STATES.contains(row.status()))
                .filter(row -> !date.equals(LocalDate.now(SCHOOL_ZONE))
                        || (!row.start().isBefore(now.toLocalTime())
                        || (row.end().isAfter(now.toLocalTime()) && !row.start().isBefore(now.toLocalTime().minusMinutes(30)))))
                .filter(row -> row.start().isBefore(DAY_END))
                .filter(row -> {
                    OffsetDateTime hiddenUntil = postponed.get(preferenceKey(email, row.id()));
                    return hiddenUntil == null || !hiddenUntil.isAfter(now.atZone(SCHOOL_ZONE).toOffsetDateTime());
                })
                .min(Comparator.comparing(AppointmentRow::start))
                .orElse(null);

        List<KpiDto> kpis = kpis(date, appointments, map.espacios(), email, role);
        return new ResumenData(date, kpis,
                timeline.stream().map(row -> toCard(row, role)).toList(),
                next == null ? null : toCard(next, role),
                progress(date, email, role),
                teacherCapacity(date, email, role),
                map.espacios());
    }

    public OcultarCitaResponse postpone(String email, String role, PosponerCitaRequest request) {
        final int appointmentId;
        try {
            appointmentId = Integer.parseInt(request.citaId());
        } catch (NumberFormatException exception) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El identificador de la cita no es válido.");
        }
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) FROM dbo.Cita c
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                WHERE c.IdCita = ? AND c.Activo = 1
                """);
        List<Object> args = new ArrayList<>(List.of(appointmentId));
        appendVisibility(sql, args, email, role);
        Integer count = jdbc.queryForObject(sql.toString(), Integer.class, args.toArray());
        if (count == null || count == 0) {
            throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró una cita accesible.");
        }
        OffsetDateTime hiddenUntil = OffsetDateTime.now(SCHOOL_ZONE).plusMinutes(request.minutos());
        postponed.entrySet().removeIf(entry -> !entry.getValue().isAfter(OffsetDateTime.now(SCHOOL_ZONE)));
        postponed.put(preferenceKey(email, appointmentId), hiddenUntil);
        return new OcultarCitaResponse(hiddenUntil);
    }

    private List<KpiDto> kpis(LocalDate date, List<AppointmentRow> appointments,
                              List<EspacioEstadoDto> spaces, String email, String role) {
        long total = appointments.size();
        long confirmed = appointments.stream().filter(row -> "Confirmada".equals(row.status())).count();
        long attendance = attendanceCount(date, email, role, true);
        long attendanceDenominator = attendanceCount(date, email, role, false);
        long occupied = spaces.stream().filter(space -> "OCUPADO".equals(space.estado())
                || "EN_CITA".equals(space.estado())).count();
        List<Integer> sparkline = new ArrayList<>(7);
        for (int offset = 6; offset >= 0; offset--) {
            sparkline.add(Math.toIntExact(countAppointments(date.minusDays(offset), date.minusDays(offset), email, role)));
        }
        long rooms = spaces.size();
        return List.of(
                new KpiDto("citasDelDia", "Citas del día", total,
                        percentage(total, countAppointments(date.minusDays(1), date.minusDays(1), email, role)), sparkline),
                new KpiDto("confirmadas", "Confirmadas", confirmed, percentage(confirmed, total), List.of()),
                new KpiDto("asistencia", "Asistencia", attendance,
                        percentage(attendance, attendanceDenominator), List.of()),
                new KpiDto("ocupacion", "Ocupación", occupied, percentage(occupied, rooms), List.of()));
    }

    private ProgresoDto progress(LocalDate date, String email, String role) {
        LocalDate weekStart = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        int elapsedDays = date.getDayOfWeek().getValue() - 1;
        LocalDate comparisonStart = weekStart.minusWeeks(1);
        LocalDate comparisonEnd = comparisonStart.plusDays(elapsedDays);
        long current = countAppointments(weekStart, date, email, role);
        long comparison = countAppointments(comparisonStart, comparisonEnd, email, role);
        return new ProgresoDto(current, comparison, percentage(current, comparison));
    }

    private List<CapacidadDocenteDto> teacherCapacity(LocalDate date, String email, String role) {
        LocalDate weekStart = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate weekEnd = weekStart.plusDays(6);
        List<AppointmentRow> dayAppointments = appointments(date, email, role);
        String teacherFilter = "DOCENTE".equals(role)
                ? " AND d.IdDocente = (SELECT IdDocente FROM dbo.Docente WHERE IdUsuario = "
                    + "(SELECT IdUsuario FROM dbo.Usuario WHERE Correo = ?))"
                : "";
        List<Object> args = new ArrayList<>();
        if ("DOCENTE".equals(role)) args.add(email);
        List<TeacherRow> teachers = jdbc.query("""
                SELECT d.IdDocente,
                       CONCAT(u.Nombres, ' ', u.ApellidoPaterno) AS Nombre
                FROM dbo.Docente d
                JOIN dbo.Usuario u ON u.IdUsuario = d.IdUsuario
                WHERE d.Activo = 1 AND u.Activo = 1
                """ + teacherFilter + " ORDER BY Nombre",
                (rs, row) -> new TeacherRow(rs.getInt("IdDocente"), rs.getString("Nombre")), args.toArray());
        if ("APODERADO".equals(role)) {
            Set<Integer> visibleTeacherIds = dayAppointments.stream().map(AppointmentRow::teacherId)
                    .collect(java.util.stream.Collectors.toSet());
            teachers = teachers.stream().filter(teacher -> visibleTeacherIds.contains(teacher.id())).toList();
        } else if (!STAFF_ROLES.contains(role) && !"DOCENTE".equals(role)) {
            teachers = List.of();
        }
        List<CapacidadDocenteDto> result = new ArrayList<>();
        for (TeacherRow teacher : teachers) {
            StringBuilder countSql = new StringBuilder("""
                    SELECT COUNT(*) FROM dbo.Cita c
                    JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                    JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                    WHERE c.IdDocente = ? AND c.Fecha BETWEEN ? AND ? AND c.Activo = 1
                      AND ec.Nombre <> N'Cancelada'
                    """);
            List<Object> countArgs = new ArrayList<>(List.of(teacher.id(), weekStart, weekEnd));
            appendVisibility(countSql, countArgs, email, role);
            Long weekCount = jdbc.queryForObject(countSql.toString(), Long.class, countArgs.toArray());
            boolean[] segments = new boolean[6];
            for (AppointmentRow appointment : dayAppointments) {
                if (appointment.teacherId() != teacher.id() || !ACTIVE_STATES.contains(appointment.status())) continue;
                for (int segment = 0; segment < segments.length; segment++) {
                    LocalTime segmentStart = DAY_START.plusMinutes(segment * 110L);
                    LocalTime segmentEnd = segmentStart.plusMinutes(110);
                    if (appointment.start().isBefore(segmentEnd) && appointment.end().isAfter(segmentStart)) {
                        segments[segment] = true;
                    }
                }
            }
            int occupiedSegments = 0;
            for (boolean segment : segments) if (segment) occupiedSegments++;
            result.add(new CapacidadDocenteDto(String.valueOf(teacher.id()), teacher.name(),
                    weekCount == null ? 0 : weekCount, segments.length, occupiedSegments));
        }
        return result;
    }

    private List<AppointmentRow> appointments(LocalDate date, String email, String role) {
        StringBuilder sql = new StringBuilder("""
                SELECT c.IdCita, c.CodigoCita, c.IdDocente,
                       CONCAT(ud.Nombres, ' ', ud.ApellidoPaterno) AS Docente,
                       CONCAT(e.Nombres, ' ', e.ApellidoPaterno,
                              COALESCE(' ' + e.ApellidoMaterno, '')) AS Estudiante,
                       COALESCE(c.IdAula, d.IdAula) AS IdAula, a.Nombre AS Espacio,
                       c.Fecha, c.HoraInicio, c.HoraFin, c.Modalidad, ec.Nombre AS Estado,
                       c.Motivo, c.VersionFila
                FROM dbo.Cita c
                JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                JOIN dbo.Estudiante e ON e.IdEstudiante = ea.IdEstudiante
                JOIN dbo.Docente d ON d.IdDocente = c.IdDocente
                JOIN dbo.Usuario ud ON ud.IdUsuario = d.IdUsuario
                LEFT JOIN dbo.Aula a ON a.IdAula = COALESCE(c.IdAula, d.IdAula)
                WHERE c.Fecha = ? AND c.Activo = 1
                """);
        List<Object> args = new ArrayList<>(List.of(date));
        appendVisibility(sql, args, email, role);
        return jdbc.query(sql.toString(), (rs, row) -> new AppointmentRow(
                rs.getInt("IdCita"), rs.getString("CodigoCita"), rs.getInt("IdDocente"),
                rs.getString("Docente"), rs.getString("Estudiante"),
                (Integer) rs.getObject("IdAula"), rs.getString("Espacio"),
                rs.getObject("Fecha", LocalDate.class), rs.getObject("HoraInicio", LocalTime.class),
                rs.getObject("HoraFin", LocalTime.class), rs.getString("Modalidad"), rs.getString("Estado"),
                rs.getString("Motivo"), Base64.getEncoder().encodeToString(rs.getBytes("VersionFila"))),
                args.toArray());
    }

    private long countAppointments(LocalDate from, LocalDate to, String email, String role) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) FROM dbo.Cita c
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                WHERE c.Fecha BETWEEN ? AND ? AND c.Activo = 1
                """);
        List<Object> args = new ArrayList<>(List.of(from, to));
        appendVisibility(sql, args, email, role);
        Long count = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return count == null ? 0 : count;
    }

    private long attendanceCount(LocalDate date, String email, String role, boolean attendedOnly) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) FROM dbo.AsistenciaCita a
                JOIN dbo.Cita c ON c.IdCita = a.IdCita
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                WHERE c.Fecha = ? AND c.Activo = 1
                """);
        if (attendedOnly) sql.append(" AND a.Asistio = 1");
        List<Object> args = new ArrayList<>(List.of(date));
        appendVisibility(sql, args, email, role);
        Long count = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return count == null ? 0 : count;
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

    private CitaCardDto toCard(AppointmentRow row, String role) {
        return new CitaCardDto(String.valueOf(row.id()), row.code(), String.valueOf(row.teacherId()),
                row.teacher(), row.student(), row.roomId() == null ? null : String.valueOf(row.roomId()),
                row.room(), row.date(), row.start(), row.end(), row.modality(), row.status(),
                row.reason(), row.version(), allowedActions(row.status(), role));
    }

    private List<String> allowedActions(String status, String role) {
        if (!ACTIVE_STATES.contains(status)) return List.of();
        if (STAFF_ROLES.contains(role) || "DOCENTE".equals(role)) {
            return status.equals("Pendiente")
                    ? List.of("CONFIRMAR", "CANCELAR", "REPROGRAMAR", "DESPLAZAR")
                    : List.of("CANCELAR", "REPROGRAMAR", "DESPLAZAR", "REGISTRAR_ASISTENCIA");
        }
        return "APODERADO".equals(role) ? List.of("CANCELAR", "REPROGRAMAR") : List.of();
    }

    private Double percentage(long numerator, long denominator) {
        return denominator == 0 ? null : Math.round((double) numerator * 1000 / denominator) / 10.0;
    }

    private String preferenceKey(String email, int appointmentId) {
        return email.toLowerCase(java.util.Locale.ROOT) + ":" + appointmentId;
    }

    private record AppointmentRow(int id, String code, int teacherId, String teacher, String student,
                                  Integer roomId, String room, LocalDate date, LocalTime start,
                                  LocalTime end, String modality, String status, String reason, String version) {
    }

    private record TeacherRow(int id, String name) {
    }
}
