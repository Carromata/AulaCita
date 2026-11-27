package pe.edu.aulacita.planner;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.aulacita.appointments.AppointmentException;
import pe.edu.aulacita.planner.PlanificadorDtos.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class PlanificadorService {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");
    private static final Set<String> ACTIVE = Set.of("Pendiente", "Confirmada");
    private static final Set<String> RESERVED = Set.of("Pendiente", "Confirmada", "En atención", "Completada", "No asistió");
    private static final Set<String> STAFF = Set.of(
            "ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA");
    private static final int MAX_MOVEMENTS = 20;
    private static final Duration PLAN_TTL = Duration.ofMinutes(5);

    private final JdbcTemplate jdbc;
    private final ConcurrentHashMap<String, StoredPlan> plans = new ConcurrentHashMap<>();

    public PlanificadorService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public PlanificadorData get(LocalDate from, String area, Integer teacherId, String email, String role) {
        LocalDate start = from.with(java.time.DayOfWeek.MONDAY);
        LocalDate end = start.plusDays(4);
        Integer ownTeacher = teacherIdFor(email, role);
        if (teacherId != null && ownTeacher != null && !teacherId.equals(ownTeacher)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "Solo puede consultar su propia agenda.");
        }
        String normalizedArea = normalizeArea(area);
        String teacherSql = """
                SELECT d.IdDocente, CONCAT(u.Nombres, ' ', u.ApellidoPaterno) AS Nombre
                FROM dbo.Docente d JOIN dbo.Usuario u ON u.IdUsuario = d.IdUsuario
                WHERE d.Activo = 1 AND u.Activo = 1
                """;
        List<Object> teacherArgs = new ArrayList<>();
        if (ownTeacher != null || teacherId != null) {
            teacherSql += " AND d.IdDocente = ?";
            teacherArgs.add(ownTeacher != null ? ownTeacher : teacherId);
        }
        teacherSql += " ORDER BY Nombre";
        List<TeacherLane> teachers = jdbc.query(teacherSql,
                (rs, row) -> new TeacherLane(rs.getInt("IdDocente"), rs.getString("Nombre")),
                teacherArgs.toArray());
        StringBuilder sql = new StringBuilder("""
                SELECT c.IdCita, c.CodigoCita, c.IdDocente,
                       CONCAT(ud.Nombres, ' ', ud.ApellidoPaterno) AS Docente,
                       CONCAT(e.Nombres, ' ', e.ApellidoPaterno, COALESCE(' ' + e.ApellidoMaterno, '')) AS Estudiante,
                       g.Nivel, COALESCE(c.IdAula, d.IdAula) AS IdAula,
                       a.Tipo AS Area, c.Fecha, c.HoraInicio, c.HoraFin, c.Modalidad,
                       ec.Nombre AS Estado, c.VersionFila
                FROM dbo.Cita c
                JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente = c.IdDocente
                JOIN dbo.Usuario ud ON ud.IdUsuario = d.IdUsuario
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                JOIN dbo.Estudiante e ON e.IdEstudiante = ea.IdEstudiante
                JOIN dbo.GradoSeccion g ON g.IdGradoSeccion = e.IdGradoSeccion
                LEFT JOIN dbo.Aula a ON a.IdAula = COALESCE(c.IdAula, d.IdAula)
                WHERE c.Activo = 1 AND c.Fecha BETWEEN ? AND ?
                """);
        List<Object> args = new ArrayList<>(List.of(start, end));
        if (ownTeacher != null || teacherId != null) {
            sql.append(" AND c.IdDocente = ?");
            args.add(ownTeacher != null ? ownTeacher : teacherId);
        }
        appendArea(sql, args, normalizedArea);
        if (!STAFF.contains(role) && !"DOCENTE".equals(role)) {
            sql.append("""
                     AND EXISTS (SELECT 1 FROM dbo.EstudianteApoderado ea2
                         JOIN dbo.Apoderado ap ON ap.IdApoderado = ea2.IdApoderado
                         JOIN dbo.Usuario au ON au.IdUsuario = ap.IdUsuario
                         WHERE ea2.IdEstudianteApoderado = c.IdEstudianteApoderado
                           AND ea2.Activo = 1 AND au.Correo = ?)
                    """);
            args.add(email);
        }
        List<AppointmentBlock> appointments = jdbc.query(sql.toString(), this::appointmentBlock, args.toArray());
        List<Integer> teacherIds = teachers.stream().map(TeacherLane::id).toList();
        List<PlanDay> days = new ArrayList<>();
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            LocalDate day = date;
            List<AppointmentBlock> dayAppointments = appointments.stream()
                    .filter(item -> item.fecha().equals(day)).toList();
            int reservedMinutes = dayAppointments.stream().filter(item -> RESERVED.contains(item.estado()))
                    .mapToInt(item -> (int) Duration.between(item.horaInicio(), item.horaFin()).toMinutes()).sum();
            days.add(new PlanDay(day, dayAppointments, availabilityMinutes(day, teacherIds), reservedMinutes));
        }
        return new PlanificadorData(start, end, 15, days,
                teacherCapacity(teachers, appointments, start), teachers, appointments);
    }

    private List<TeacherCapacity> teacherCapacity(List<TeacherLane> teachers,
                                                  List<AppointmentBlock> appointments,
                                                  LocalDate weekStart) {
        List<TeacherCapacity> result = new ArrayList<>();
        for (TeacherLane teacher : teachers) {
            int available = 0;
            int reserved = 0;
            for (int day = 0; day < 5; day++) {
                LocalDate date = weekStart.plusDays(day);
                available += availabilityMinutes(date, List.of(teacher.id()));
                reserved += appointments.stream()
                        .filter(item -> item.docenteId() == teacher.id() && item.fecha().equals(date)
                                && RESERVED.contains(item.estado()))
                        .mapToInt(item -> (int) Duration.between(item.horaInicio(), item.horaFin()).toMinutes())
                        .sum();
            }
            if (available > reserved) {
                result.add(new TeacherCapacity(teacher.id(), teacher.nombre(), available, reserved));
            }
        }
        return result;
    }

    private int availabilityMinutes(LocalDate date, List<Integer> teacherIds) {
        if (teacherIds.isEmpty()) return 0;
        String teacherFilter = " AND IdDocente IN (" + String.join(",",
                java.util.Collections.nCopies(teacherIds.size(), "?")) + ")";
        List<Object> args = new ArrayList<>(List.of(date.getDayOfWeek().getValue(), date, date));
        args.addAll(teacherIds);
        Integer minutes = jdbc.queryForObject("""
                SELECT ISNULL(SUM(DATEDIFF(MINUTE,
                    CASE WHEN HoraInicio < CONVERT(time(0),'08:00') THEN CONVERT(time(0),'08:00') ELSE HoraInicio END,
                    CASE WHEN HoraFin > CONVERT(time(0),'19:00') THEN CONVERT(time(0),'19:00') ELSE HoraFin END)),0)
                FROM dbo.DisponibilidadDocente
                WHERE Activo=1 AND DiaSemana=? AND VigenteDesde<=?
                  AND (VigenteHasta IS NULL OR VigenteHasta>=?)
                  AND HoraInicio<CONVERT(time(0),'19:00') AND HoraFin>CONVERT(time(0),'08:00')
                """ + teacherFilter, Integer.class, args.toArray());
        return minutes == null ? 0 : minutes;
    }

    public PlanificadorHuecos freeSlots(LocalDate date, int duration, String area,
                                        Integer teacherId, String email, String role) {
        if (duration < 15 || duration > 240 || duration % 15 != 0) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST,
                    "La duración debe ser múltiplo de 15 minutos entre 15 y 240.");
        }
        PlanificadorData planner = get(date, area, teacherId, email, role);
        List<FreeTeacher> result = new ArrayList<>();
        for (TeacherLane teacher : planner.docentes()) {
            List<Slot> slots = new ArrayList<>();
            for (LocalTime start = LocalTime.of(8, 0); !start.plusMinutes(duration).isAfter(LocalTime.of(19, 0));
                 start = start.plusMinutes(15)) {
                LocalTime end = start.plusMinutes(duration);
                if (!date.atTime(start).atZone(SCHOOL_ZONE).isAfter(java.time.ZonedDateTime.now(SCHOOL_ZONE))) continue;
                if (withinAvailability(teacher.id(), date, start, end)
                        && slotClear(teacher.id(), date, start, end, Set.of())) {
                    slots.add(new Slot(start, end));
                }
            }
            result.add(new FreeTeacher(teacher.id(), teacher.nombre(), slots));
        }
        return new PlanificadorHuecos(date, duration, result);
    }

    public synchronized ReschedulePlan simulate(String email, String role, SimulationRequest request) {
        requireScheduler(role);
        StoredAppointment selected = findAppointment(request.citaId());
        authorizeTeacher(email, role, selected.teacherId());
        if (!ACTIVE.contains(selected.status())) {
            throw conflict("No se pueden reprogramar citas terminales o en atención.");
        }
        verifyVersion(request.version(), selected.version());
        if (selected.date().atTime(selected.start()).atZone(SCHOOL_ZONE)
                .isBefore(java.time.ZonedDateTime.now(SCHOOL_ZONE))) {
            throw conflict("No se puede mover una cita que ya inició.");
        }
        LocalDate destinationDate = request.fechaDestino();
        LocalTime targetStart = request.horaInicioDestino();
        String mode = request.modo().toUpperCase(Locale.ROOT);
        if (!Set.of("INDIVIDUAL", "CADENA_POSTERIOR", "BLOQUE_SELECCIONADO").contains(mode)) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Modo de reprogramación no válido.");
        }
        List<StoredAppointment> source = appointmentsForTeacher(selected.teacherId(), selected.date());
        List<StoredAppointment> moving = buildMovements(selected, source, destinationDate, targetStart,
                mode, request.citaIds());
        if (moving.size() > MAX_MOVEMENTS) throw conflict("El plan supera el límite de 20 citas.");
        Set<Integer> movingIds = moving.stream().map(StoredAppointment::id).collect(java.util.stream.Collectors.toSet());
        List<Movement> movements = new ArrayList<>();
        for (StoredAppointment appointment : moving) {
            LocalDateTime target = targetFor(appointment, selected, destinationDate, targetStart, mode, moving);
            LocalTime targetEnd = target.toLocalTime().plusMinutes(appointment.duration());
            if (!target.toLocalDate().equals(destinationDate) || targetEnd.isAfter(LocalTime.of(19, 0))
                    || target.toLocalTime().isBefore(LocalTime.of(8, 0))
                    || !destinationDate.atTime(target.toLocalTime()).atZone(SCHOOL_ZONE)
                    .isAfter(java.time.ZonedDateTime.now(SCHOOL_ZONE))) {
                throw conflict("El movimiento deja el horario escolar o no es futuro.");
            }
            if (!withinAvailability(appointment.teacherId(), destinationDate, target.toLocalTime(), targetEnd)) {
                throw conflict("El horario destino está fuera de la disponibilidad del docente.");
            }
            if (!slotClear(appointment.teacherId(), destinationDate, target.toLocalTime(), targetEnd, movingIds,
                    appointment.id(), appointment.relationId(), appointment.roomId())) {
                throw conflict("El horario destino choca con otra cita, bloqueo o espacio reservado.");
            }
            movements.add(new Movement(String.valueOf(appointment.id()), encode(appointment.version()),
                    new TimeRange(appointment.date(), appointment.start(), appointment.end()),
                    new TimeRange(destinationDate, target.toLocalTime(), targetEnd)));
        }
        movements.sort(Comparator.comparing(m -> m.destino().horaInicio()));
        String planId = UUID.randomUUID().toString();
        OffsetDateTime expires = OffsetDateTime.now(SCHOOL_ZONE).plus(PLAN_TTL);
        plans.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(OffsetDateTime.now(SCHOOL_ZONE)));
        plans.put(planId, new StoredPlan(email.toLowerCase(Locale.ROOT), expires, movements));
        return new ReschedulePlan(planId, expires.toString(), movements.size() > 1, movements,
                movements.size() > 1 ? List.of("Se desplazarán citas en cadena; confirme todos los movimientos.") : List.of());
    }

    @Transactional
    public synchronized List<AppointmentBlock> commit(String email, String role, CommitRequest request) {
        requireScheduler(role);
        StoredPlan plan = plans.get(request.planId());
        if (plan == null || !plan.actor().equals(email.toLowerCase(Locale.ROOT))
                || plan.expiresAt().isBefore(OffsetDateTime.now(SCHOOL_ZONE))) {
            plans.remove(request.planId());
            throw conflict("El plan venció o no pertenece a esta sesión. Simule nuevamente.");
        }
        if (plan.movements().size() > 1 && !request.confirmado()) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Debe confirmar todos los movimientos del plan.");
        }
        Set<Integer> movingIds = plan.movements().stream().map(movement -> Integer.parseInt(movement.citaId()))
                .collect(java.util.stream.Collectors.toSet());
        if (movingIds.size() != plan.movements().size()) {
            throw conflict("El plan contiene movimientos duplicados.");
        }
        plan.movements().stream()
                .flatMap(movement -> java.util.stream.Stream.of(movement.origen().fecha(), movement.destino().fecha()))
                .distinct().sorted().forEach(date -> acquireLock("AulaCita:reserva:" + date));
        List<StoredAppointment> currentAppointments = new ArrayList<>();
        for (Movement movement : plan.movements()) {
            StoredAppointment current = findAppointment(movement.citaId());
            if (!ACTIVE.contains(current.status())) throw conflict("Una cita del plan dejó de estar activa.");
            verifyVersion(movement.version(), current.version());
            if (!new TimeRange(current.date(), current.start(), current.end()).equals(movement.origen())) {
                throw conflict("El horario de una cita cambió; simule nuevamente.");
            }
            if (!withinAvailability(current.teacherId(), movement.destino().fecha(),
                    movement.destino().horaInicio(), movement.destino().horaFin())
                    || !slotClear(current.teacherId(), movement.destino().fecha(),
                    movement.destino().horaInicio(), movement.destino().horaFin(), movingIds,
                    current.id(), current.relationId(), current.roomId())) {
                throw conflict("La disponibilidad cambió; el plan ya no se puede aplicar.");
            }
            if (movement.destino().fecha().atTime(movement.destino().horaInicio())
                    .atZone(SCHOOL_ZONE).isBefore(java.time.ZonedDateTime.now(SCHOOL_ZONE))) {
                throw conflict("No se pueden reprogramar citas a un horario que ya inició.");
            }
            currentAppointments.add(current);
        }
        for (int i = 0; i < plan.movements().size(); i++) {
            Movement first = plan.movements().get(i);
            for (int j = i + 1; j < plan.movements().size(); j++) {
                Movement second = plan.movements().get(j);
                StoredAppointment firstCurrent = currentAppointments.get(i);
                StoredAppointment secondCurrent = currentAppointments.get(j);
                if (first.destino().fecha().equals(second.destino().fecha())
                        && first.destino().horaInicio().isBefore(second.destino().horaFin())
                        && first.destino().horaFin().isAfter(second.destino().horaInicio())
                        && (firstCurrent.teacherId() == secondCurrent.teacherId()
                        || firstCurrent.relationId() == secondCurrent.relationId()
                        || (firstCurrent.roomId() != null && firstCurrent.roomId().equals(secondCurrent.roomId())))) {
                    throw conflict("Los movimientos del plan se superponen.");
                }
            }
        }
        List<AppointmentBlock> updated = new ArrayList<>();
        int actor = userId(email);
        for (int index = 0; index < plan.movements().size(); index++) {
            Movement movement = plan.movements().get(index);
            int id = Integer.parseInt(movement.citaId());
            StoredAppointment current = currentAppointments.get(index);
            int changed = jdbc.update("""
                    UPDATE dbo.Cita
                    SET Fecha = ?, HoraInicio = ?, HoraFin = ?, FechaActualizacion = SYSUTCDATETIME()
                    WHERE IdCita = ? AND Activo = 1 AND VersionFila = ?
                      AND IdEstadoCita = (SELECT IdEstadoCita FROM dbo.EstadoCita WHERE Nombre = ?)
                    """, movement.destino().fecha(), movement.destino().horaInicio(), movement.destino().horaFin(),
                    id, current.version(), current.status());
            if (changed != 1) throw conflict("Una cita cambió durante la operación; no se aplicó el plan.");
            jdbc.update("""
                    INSERT INTO dbo.HistorialCita (IdCita, IdUsuario, Evento, EstadoAnterior, EstadoNuevo, Detalle)
                    VALUES (?, ?, N'HORARIO_ACTUALIZADO', ?, ?, ?)
                    """, id, actor, current.status(), current.status(),
                    "Reprogramación confirmada desde Planificador a " + movement.destino().fecha()
                            + " " + movement.destino().horaInicio());
            updated.add(findBlock(id));
        }
        plans.remove(request.planId());
        return updated;
    }

    private List<StoredAppointment> buildMovements(StoredAppointment selected, List<StoredAppointment> source,
                                                   LocalDate destinationDate, LocalTime targetStart,
                                                   String mode, List<String> selectedIds) {
        List<StoredAppointment> sorted = source.stream().filter(a -> ACTIVE.contains(a.status()))
                .sorted(Comparator.comparing(StoredAppointment::start)).toList();
        if ("INDIVIDUAL".equals(mode)) return List.of(selected);
        if ("BLOQUE_SELECCIONADO".equals(mode)) {
            Set<Integer> ids = new HashSet<>();
            ids.add(selected.id());
            if (selectedIds != null) for (String id : selectedIds) ids.add(parseId(id));
            List<StoredAppointment> chosen = sorted.stream().filter(a -> ids.contains(a.id())).toList();
            if (chosen.size() != ids.size() || chosen.stream().anyMatch(a -> a.teacherId() != selected.teacherId())) {
                throw new AppointmentException(HttpStatus.BAD_REQUEST, "La selección contiene citas no válidas.");
            }
            return chosen;
        }
        List<StoredAppointment> chain = new ArrayList<>();
        chain.add(selected);
        LocalTime cursor = targetStart.plusMinutes(selected.duration());
        for (StoredAppointment appointment : sorted) {
            if (appointment.id() == selected.id() || appointment.start().isBefore(selected.start())) continue;
            if (appointment.start().isBefore(cursor)) {
                chain.add(appointment);
                cursor = cursor.plusMinutes(appointment.duration());
            } else {
                break;
            }
            if (chain.size() > MAX_MOVEMENTS) break;
        }
        return chain;
    }

    private LocalDateTime targetFor(StoredAppointment appointment, StoredAppointment selected,
                                    LocalDate targetDate, LocalTime targetStart, String mode,
                                    List<StoredAppointment> moving) {
        if (appointment.id() == selected.id()) return targetDate.atTime(targetStart);
        if ("BLOQUE_SELECCIONADO".equals(mode)) {
            long delta = Duration.between(selected.start(), targetStart).toMinutes();
            return targetDate.atTime(appointment.start().plusMinutes(delta));
        }
        List<StoredAppointment> sorted = moving.stream()
                .sorted(Comparator.comparing(StoredAppointment::start)).toList();
        LocalTime cursor = targetStart.plusMinutes(selected.duration());
        for (StoredAppointment item : sorted) {
            if (item.id() == selected.id() || item.start().isBefore(selected.start())) continue;
            if (item.id() == appointment.id()) return targetDate.atTime(cursor);
            cursor = cursor.plusMinutes(item.duration());
        }
        return targetDate.atTime(appointment.start());
    }

    private boolean slotClear(int teacherId, LocalDate date, LocalTime start, LocalTime end, Set<Integer> ignored) {
        return slotClear(teacherId, date, start, end, ignored, -1, -1, null);
    }

    private boolean slotClear(int teacherId, LocalDate date, LocalTime start, LocalTime end, Set<Integer> ignored,
                              int currentId, int relationId, Integer roomId) {
        String exclusions = ignored.isEmpty() ? "" :
                " AND c.IdCita NOT IN (" + String.join(",", ignored.stream().map(String::valueOf).toList()) + ")";
        String roomConflict = roomId == null ? "" : " OR COALESCE(c.IdAula, d.IdAula) = ?";
        String sql = """
                SELECT COUNT(*) FROM dbo.Cita c
                JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente = c.IdDocente
                LEFT JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                WHERE c.Activo = 1 AND ec.Nombre IN (N'Pendiente', N'Confirmada', N'En atención')
                  AND c.Fecha = ? AND c.IdCita <> ?
                  AND c.HoraInicio < ? AND c.HoraFin > ?
                  AND (c.IdDocente = ? OR (? <> -1 AND c.IdEstudianteApoderado = ?)
                """ + roomConflict + ")" + exclusions;
        List<Object> args = new ArrayList<>(List.of(date, currentId, end, start, teacherId, relationId, relationId));
        if (roomId != null) args.add(roomId);
        Integer conflicts = jdbc.queryForObject(sql, Integer.class, args.toArray());
        if (conflicts != null && conflicts > 0) return false;
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.BloqueoDocente
                WHERE IdDocente = ? AND Inicio < ? AND Fin > ?
                """, Integer.class, teacherId, date.atTime(end), date.atTime(start)) == 0;
    }

    private boolean withinAvailability(int teacherId, LocalDate date, LocalTime start, LocalTime end) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.DisponibilidadDocente
                WHERE IdDocente = ? AND DiaSemana = ? AND Activo = 1
                  AND VigenteDesde <= ? AND (VigenteHasta IS NULL OR VigenteHasta >= ?)
                  AND HoraInicio <= ? AND HoraFin >= ?
                """, Integer.class, teacherId, date.getDayOfWeek().getValue(), date, date, start, end);
        return count != null && count > 0;
    }

    private List<StoredAppointment> appointmentsForTeacher(int teacherId, LocalDate date) {
        return jdbc.query("""
                SELECT c.IdCita,c.IdDocente,c.IdEstudianteApoderado,c.Fecha,c.HoraInicio,c.HoraFin,
                       ec.Nombre AS Estado,c.VersionFila,COALESCE(c.IdAula,d.IdAula) AS IdAula
                FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente=c.IdDocente
                WHERE c.IdDocente=? AND c.Fecha=? AND c.Activo=1
                ORDER BY c.HoraInicio
                """, (rs, row) -> stored(rs), teacherId, date);
    }

    private StoredAppointment findAppointment(String id) {
        int appointmentId = parseId(id);
        List<StoredAppointment> rows = jdbc.query("""
                SELECT c.IdCita,c.IdDocente,c.IdEstudianteApoderado,c.Fecha,c.HoraInicio,c.HoraFin,
                       ec.Nombre AS Estado,c.VersionFila,COALESCE(c.IdAula,d.IdAula) AS IdAula
                FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente=c.IdDocente
                WHERE c.IdCita=? AND c.Activo=1
                """, (rs, row) -> stored(rs), appointmentId);
        if (rows.isEmpty()) throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró la cita.");
        return rows.get(0);
    }

    private AppointmentBlock findBlock(int id) {
        return jdbc.query("""
                SELECT c.IdCita,c.CodigoCita,c.IdDocente,CONCAT(u.Nombres,' ',u.ApellidoPaterno) AS Docente,
                       CONCAT(e.Nombres,' ',e.ApellidoPaterno) AS Estudiante,g.Nivel,
                       a.Tipo AS Area,c.Fecha,c.HoraInicio,c.HoraFin,c.Modalidad,ec.Nombre AS Estado,c.VersionFila
                FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente=c.IdDocente JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado=c.IdEstudianteApoderado
                JOIN dbo.Estudiante e ON e.IdEstudiante=ea.IdEstudiante
                JOIN dbo.GradoSeccion g ON g.IdGradoSeccion=e.IdGradoSeccion
                LEFT JOIN dbo.Aula a ON a.IdAula=COALESCE(c.IdAula,d.IdAula)
                WHERE c.IdCita=?
                """, rs -> { rs.next(); return appointmentBlock(rs, 0); }, id);
    }

    private AppointmentBlock appointmentBlock(ResultSet rs, int row) throws SQLException {
        String area = rs.getString("Area");
        return new AppointmentBlock(String.valueOf(rs.getInt("IdCita")), rs.getString("CodigoCita"),
                rs.getInt("IdDocente"), rs.getString("Docente"), rs.getString("Estudiante"),
                rs.getString("Nivel"), area, rs.getObject("Fecha", LocalDate.class),
                rs.getObject("HoraInicio", LocalTime.class), rs.getObject("HoraFin", LocalTime.class),
                rs.getString("Modalidad"), rs.getString("Estado"), encode(rs.getBytes("VersionFila")));
    }

    private StoredAppointment stored(ResultSet rs) throws SQLException {
        LocalTime start = rs.getObject("HoraInicio", LocalTime.class);
        LocalTime end = rs.getObject("HoraFin", LocalTime.class);
        return new StoredAppointment(rs.getInt("IdCita"), rs.getInt("IdDocente"),
                rs.getInt("IdEstudianteApoderado"), rs.getObject("Fecha", LocalDate.class), start, end,
                rs.getString("Estado"), rs.getBytes("VersionFila"),
                (Integer) rs.getObject("IdAula"), (int) Duration.between(start, end).toMinutes());
    }

    private void appendArea(StringBuilder sql, List<Object> args, String area) {
        if ("PRIMARIA".equals(area) || "SECUNDARIA".equals(area)) {
            sql.append(" AND UPPER(g.Nivel) = ?");
            args.add(area);
        } else if ("DIRECCION".equals(area)) {
            sql.append(" AND (UPPER(a.Tipo) = 'DIRECCION' OR UPPER(a.Nombre) = N'DIRECCIÓN')");
        }
    }

    private String normalizeArea(String area) {
        String value = area == null ? "TODOS" : area.trim().toUpperCase(Locale.ROOT)
                .replace("Ó", "O").replace("Í", "I");
        if (!Set.of("TODOS", "PRIMARIA", "SECUNDARIA", "DIRECCION").contains(value)) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Área del planificador no válida.");
        }
        return value;
    }

    private Integer teacherIdFor(String email, String role) {
        if (!"DOCENTE".equals(role)) return null;
        Integer id = jdbc.query("""
                SELECT d.IdDocente FROM dbo.Docente d JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                WHERE u.Correo=? AND d.Activo=1 AND u.Activo=1
                """, rs -> rs.next() ? rs.getInt(1) : null, email);
        if (id == null) throw new AppointmentException(HttpStatus.FORBIDDEN, "El perfil docente no está disponible.");
        return id;
    }

    private void authorizeTeacher(String email, String role, int teacherId) {
        Integer own = teacherIdFor(email, role);
        if (own != null && own != teacherId) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "Solo puede modificar sus propias citas.");
        }
    }

    private void requireScheduler(String role) {
        if (!STAFF.contains(role) && !"DOCENTE".equals(role)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "No tiene permiso para reprogramar citas.");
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
            int value = Integer.parseInt(raw);
            if (value > 0) return value;
        } catch (NumberFormatException ignored) {
            // Return a client-facing validation error below.
        }
        throw new AppointmentException(HttpStatus.BAD_REQUEST, "El identificador de la cita no es válido.");
    }

    private void verifyVersion(String expected, byte[] actual) {
        try {
            if (!java.security.MessageDigest.isEqual(Base64.getDecoder().decode(expected), actual)) {
                throw conflict("La cita cambió; actualice la agenda e intente nuevamente.");
            }
        } catch (IllegalArgumentException ex) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "La versión de la cita no es válida.");
        }
    }

    private String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private void acquireLock(String resource) {
        Integer result = jdbc.queryForObject("""
                DECLARE @lockResult int;
                EXEC @lockResult = sys.sp_getapplock @Resource=?, @LockMode='Exclusive',
                    @LockOwner='Transaction', @LockTimeout=10000;
                SELECT @lockResult;
                """, Integer.class, resource);
        if (result == null || result < 0) throw conflict("No se pudo bloquear el horario.");
    }

    private AppointmentException conflict(String message) {
        return new AppointmentException(HttpStatus.CONFLICT, message);
    }

    private record StoredAppointment(int id, int teacherId, int relationId, LocalDate date,
                                     LocalTime start, LocalTime end, String status, byte[] version,
                                     Integer roomId, int duration) {
    }

    private record StoredPlan(String actor, OffsetDateTime expiresAt, List<Movement> movements) {
    }
}
