package pe.edu.aulacita.team;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.aulacita.appointments.*;
import pe.edu.aulacita.school.SchoolDtos;
import pe.edu.aulacita.school.SchoolService;
import pe.edu.aulacita.team.EquipoDtos.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static pe.edu.aulacita.appointments.AppointmentDtos.*;

@Service
public class EquipoService {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");
    private static final Set<String> STAFF = Set.of("Docente", "Apoderado", "Coordinador", "Director",
            "Secretaria", "Administrador");
    private final JdbcTemplate jdbc;
    private final SchoolService school;
    private final AppointmentService appointments;

    public EquipoService(JdbcTemplate jdbc, SchoolService school, AppointmentService appointments) {
        this.jdbc = jdbc;
        this.school = school;
        this.appointments = appointments;
    }

    public EquipoData data(String actorRole, String role, String level, String email) {
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
        LocalDate sunday = monday.plusDays(6);
        boolean canManageSchedules = Set.of("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA", "DOCENTE")
                .contains(actorRole);
        return new EquipoData(directory(actorRole, role, level, monday, sunday),
                canManageSchedules ? appointments.myAvailability(email, actorRole) : List.of(),
                canManageSchedules ? appointments.blocks(email, actorRole, today, today.plusDays(30)) : List.of());
    }

    public List<Member> directory(String actorRole, String role, String level, LocalDate from, LocalDate to) {
        StringBuilder sql = new StringBuilder("""
                SELECT u.IdUsuario, u.Correo, u.Nombres AS Nombres, u.ApellidoPaterno,
                       u.ApellidoMaterno, u.Celular, u.TipoDocumento, u.NumeroDocumento,
                       CONCAT(u.Nombres, ' ', u.ApellidoPaterno,
                       COALESCE(' ' + u.ApellidoMaterno, '')) AS Nombre, r.Nombre AS Rol, u.Activo,
                       d.IdDocente, d.NivelOperativo, d.AreaOperativa, d.IdAula, a.Nombre AS Aula
                FROM dbo.Usuario u JOIN dbo.Rol r ON r.IdRol = u.IdRol
                LEFT JOIN dbo.Docente d ON d.IdUsuario = u.IdUsuario
                LEFT JOIN dbo.Aula a ON a.IdAula = d.IdAula
                WHERE r.Nombre IN (N'Docente', N'Apoderado', N'Coordinador', N'Director', N'Secretaria',
                                   N'Administrador')
                """);
        List<Object> args = new ArrayList<>();
        if ("ADMINISTRADOR".equals(actorRole)) {
            sql.append(" AND r.Nombre IN (N'Docente', N'Apoderado')");
        } else if (!"SUPERADMINISTRADOR".equals(actorRole)) {
            sql.append(" AND 1 = 0");
        }
        if (role != null && !role.isBlank()) {
            String normalized = role.trim();
            if (!STAFF.contains(normalized)) throw badRequest("El rol indicado no es válido.");
            sql.append(" AND r.Nombre = ?");
            args.add(normalized);
        }
        if (level != null && !level.isBlank()) {
            sql.append(" AND UPPER(d.NivelOperativo) = ?");
            args.add(level.trim().toUpperCase(Locale.ROOT));
        }
        sql.append(" ORDER BY r.Nombre, u.ApellidoPaterno, u.Nombres");
        List<Member> members = jdbc.query(sql.toString(), (rs, row) -> member(rs, from, to), args.toArray());
        return members;
    }

    public MemberDetail detail(int teacherId, String actorRole) {
        Member teacher = jdbc.query("""
                SELECT u.IdUsuario,u.Correo,u.Nombres AS Nombres,u.ApellidoPaterno,u.ApellidoMaterno,
                       u.Celular,u.TipoDocumento,u.NumeroDocumento,
                       CONCAT(u.Nombres,' ',u.ApellidoPaterno,
                       COALESCE(' '+u.ApellidoMaterno,'')) AS Nombre,r.Nombre AS Rol,u.Activo,
                       d.IdDocente,d.NivelOperativo,d.AreaOperativa,d.IdAula,a.Nombre AS Aula
                FROM dbo.Docente d JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                JOIN dbo.Rol r ON r.IdRol=u.IdRol LEFT JOIN dbo.Aula a ON a.IdAula=d.IdAula
                WHERE d.IdDocente=?
                """, rs -> rs.next() ? member(rs, LocalDate.now(SCHOOL_ZONE),
                LocalDate.now(SCHOOL_ZONE).plusDays(6)) : null, teacherId);
        if (teacher == null) throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el docente.");
        if ("ADMINISTRADOR".equals(actorRole) && !"Docente".equals(teacher.role())) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "No tiene permiso para consultar este perfil.");
        }
        List<AvailabilityView> availability = jdbc.query("""
                SELECT IdDisponibilidad,IdDocente,DiaSemana,HoraInicio,HoraFin,VigenteDesde,VigenteHasta,
                       DuracionMinutos,Activo
                FROM dbo.DisponibilidadDocente WHERE IdDocente=? ORDER BY DiaSemana,HoraInicio
                """, (rs, row) -> availability(rs), teacherId);
        return new MemberDetail(teacher, availability);
    }

    @Transactional
    public CreateMemberResponse create(String actorRole, MemberInput input) {
        SchoolDtos.UserAdminView account = school.createUser(actorRole, new SchoolDtos.UserCreateRequest(
                input.email(), input.password(), input.firstName(), input.lastName(), input.motherLastName(),
                input.role(), input.phone(), input.documentType(), input.documentNumber()));
        if ("Docente".equals(input.role())) saveTeacherAssignment(account.id(), input.level(), input.area(), input.roomId());
        Member created = findByUserId(account.id());
        return new CreateMemberResponse(created, account);
    }

    @Transactional
    public Member update(String actorRole, String actorEmail, int userId, MemberUpdate input) {
        SchoolDtos.UserAdminView updated = school.updateUser(actorRole, actorEmail, userId,
                new SchoolDtos.UserUpdateRequest(input.firstName(), input.lastName(), input.motherLastName(),
                        input.role(), input.active(), input.phone(), input.documentType(), input.documentNumber()));
        if ("Docente".equals(input.role())) {
            saveTeacherAssignment(userId, input.level(), input.area(), input.roomId());
        }
        return findByUserId(updated.id());
    }

    @Transactional
    public void setActive(String actorRole, String email, int userId, boolean active) {
        school.setUserActive(actorRole, email, userId, active);
    }

    @Transactional
    public AvailabilityView createAvailability(String email, String role, int teacherId, AvailabilityRequest request) {
        requireTeacher(teacherId);
        AvailabilityRequest assigned = new AvailabilityRequest(teacherId, request.dayOfWeek(),
                request.startTime(), request.endTime(), request.validFrom(), request.validUntil(),
                request.durationMinutes());
        return appointments.createAvailability(email, role, assigned);
    }

    @Transactional
    public AvailabilityView updateAvailability(String email, String role, int id, AvailabilityUpdateRequest request) {
        Integer actualTeacher = jdbc.query("SELECT IdDocente FROM dbo.DisponibilidadDocente WHERE IdDisponibilidad=?",
                rs -> rs.next() ? rs.getInt(1) : null, id);
        if (actualTeacher == null) throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el horario.");
        if (request.teacherId() != null && !request.teacherId().equals(actualTeacher)) {
            throw badRequest("El horario no pertenece al docente indicado.");
        }
        return appointments.updateAvailability(email, role, id, new AvailabilityUpdateRequest(actualTeacher,
                request.dayOfWeek(), request.startTime(), request.endTime(), request.validFrom(),
                request.validUntil(), request.durationMinutes(), request.active()));
    }

    @Transactional
    public void deactivateAvailability(String email, String role, int id) {
        AvailabilityView availability = jdbc.query("""
                SELECT IdDisponibilidad,IdDocente,DiaSemana,HoraInicio,HoraFin,VigenteDesde,VigenteHasta,
                       DuracionMinutos,Activo FROM dbo.DisponibilidadDocente WHERE IdDisponibilidad=?
                """, rs -> rs.next() ? availability(rs) : null, id);
        if (availability == null) throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el horario.");
        appointments.updateAvailability(email, role, id, new AvailabilityUpdateRequest(
                availability.teacherId(), availability.dayOfWeek(), availability.startTime(), availability.endTime(),
                availability.validFrom(), availability.validUntil(), availability.durationMinutes(), false));
    }

    public List<AvailabilityView> availability(int teacherId, String actorRole) {
        requireTeacher(teacherId);
        if ("ADMINISTRADOR".equals(actorRole)) {
            Integer count = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM dbo.Docente d JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                    JOIN dbo.Rol r ON r.IdRol=u.IdRol
                    WHERE d.IdDocente=? AND r.Nombre=N'Docente'
                    """, Integer.class, teacherId);
            if (count == null || count == 0) throw new AppointmentException(HttpStatus.FORBIDDEN,
                    "No tiene permiso para consultar esta disponibilidad.");
        }
        return jdbc.query("""
                SELECT IdDisponibilidad,IdDocente,DiaSemana,HoraInicio,HoraFin,VigenteDesde,VigenteHasta,
                       DuracionMinutos,Activo
                FROM dbo.DisponibilidadDocente WHERE IdDocente=? ORDER BY DiaSemana,HoraInicio
                """, (rs, row) -> availability(rs), teacherId);
    }

    private Member findByUserId(int id) {
        return jdbc.query("""
                SELECT u.IdUsuario,u.Correo,u.Nombres AS Nombres,u.ApellidoPaterno,u.ApellidoMaterno,
                       u.Celular,u.TipoDocumento,u.NumeroDocumento,
                       CONCAT(u.Nombres,' ',u.ApellidoPaterno,
                       COALESCE(' '+u.ApellidoMaterno,'')) AS Nombre,r.Nombre AS Rol,u.Activo,
                       d.IdDocente,d.NivelOperativo,d.AreaOperativa,d.IdAula,a.Nombre AS Aula
                FROM dbo.Usuario u JOIN dbo.Rol r ON r.IdRol=u.IdRol
                LEFT JOIN dbo.Docente d ON d.IdUsuario=u.IdUsuario
                LEFT JOIN dbo.Aula a ON a.IdAula=d.IdAula WHERE u.IdUsuario=?
                """, rs -> rs.next() ? member(rs, LocalDate.now(SCHOOL_ZONE),
                LocalDate.now(SCHOOL_ZONE).plusDays(6)) : null, id);
    }

    private void saveTeacherAssignment(int userId, String level, String area, Integer roomId) {
        if (level != null && !level.isBlank()
                && !Set.of("INICIAL", "PRIMARIA", "SECUNDARIA").contains(level.trim().toUpperCase(Locale.ROOT))) {
            throw badRequest("El nivel operativo indicado no es válido.");
        }
        if (roomId != null && jdbc.queryForObject(
                "SELECT COUNT(*) FROM dbo.Aula WHERE IdAula=? AND Activo=1 AND EstadoOperativo='OPERATIVO'",
                Integer.class, roomId) == 0) {
            throw badRequest("El aula base debe existir y estar operativa.");
        }
        jdbc.update("""
                UPDATE dbo.Docente SET NivelOperativo=?,AreaOperativa=?,IdAula=?
                WHERE IdUsuario=?
                """, blankToNull(level), blankToNull(area), roomId, userId);
    }

    private Member member(ResultSet rs, LocalDate from, LocalDate to) throws SQLException {
        Integer teacherId = "Docente".equals(rs.getString("Rol")) ? (Integer) rs.getObject("IdDocente") : null;
        List<AvailabilityView> windows = teacherId == null ? List.of()
                : availability(teacherId, "SUPERADMINISTRADOR");
        Integer capacity = teacherId == null ? null : availableMinutes(windows, from, to);
        Integer reserved = teacherId == null ? null : reservedMinutes(teacherId, from, to);
        Integer completed = teacherId == null ? null : jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                WHERE c.IdDocente=? AND c.Activo=1 AND c.Fecha BETWEEN ? AND ? AND ec.Nombre=N'Completada'
                """, Integer.class, teacherId, from, to);
        Integer today = teacherId == null ? null : jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.Cita c WHERE c.IdDocente=? AND c.Fecha=? AND c.Activo=1
                """, Integer.class, teacherId, LocalDate.now(SCHOOL_ZONE));
        return new Member(rs.getInt("IdUsuario"), teacherId, rs.getString("Correo"), rs.getString("Nombre"),
                rs.getString("Nombres"), rs.getString("ApellidoPaterno"), rs.getString("ApellidoMaterno"),
                rs.getString("Rol"), rs.getString("Celular"), rs.getString("TipoDocumento"),
                rs.getString("NumeroDocumento"), rs.getString("NivelOperativo"), rs.getString("AreaOperativa"),
                (Integer) rs.getObject("IdAula"), rs.getString("Aula"), rs.getBoolean("Activo"),
                capacity, reserved, completed, today, teacherId == null ? null : nextFreeDate(teacherId, windows));
    }

    private int availableMinutes(List<AvailabilityView> windows, LocalDate from, LocalDate to) {
        int total = 0;
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            for (AvailabilityView window : windows) {
                if (window.active() && window.dayOfWeek() == day.getDayOfWeek().getValue()
                        && !day.isBefore(window.validFrom())
                        && (window.validUntil() == null || !day.isAfter(window.validUntil()))) {
                    total += (int) java.time.Duration.between(window.startTime(), window.endTime()).toMinutes();
                }
            }
        }
        return total;
    }

    private int reservedMinutes(int teacherId, LocalDate from, LocalDate to) {
        Integer result = jdbc.queryForObject("""
                SELECT COALESCE(SUM(DATEDIFF(minute,c.HoraInicio,c.HoraFin)),0)
                FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                WHERE c.IdDocente=? AND c.Activo=1 AND c.Fecha BETWEEN ? AND ?
                  AND ec.Nombre IN (N'Pendiente',N'Confirmada',N'En atención',N'Completada')
                """, Integer.class, teacherId, from, to);
        return result == null ? 0 : result;
    }

    private LocalDate nextFreeDate(int teacherId, List<AvailabilityView> windows) {
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        List<BusyAppointment> busyAppointments = jdbc.query("""
                SELECT c.Fecha,c.HoraInicio,c.HoraFin
                FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                WHERE c.IdDocente=? AND c.Fecha BETWEEN ? AND ? AND c.Activo=1
                  AND ec.Nombre IN (N'Pendiente',N'Confirmada')
                """, (rs, row) -> new BusyAppointment(rs.getDate("Fecha").toLocalDate(),
                rs.getTime("HoraInicio").toLocalTime(), rs.getTime("HoraFin").toLocalTime()),
                teacherId, today, today.plusDays(30));
        for (LocalDate day = today; !day.isAfter(today.plusDays(30)); day = day.plusDays(1)) {
            for (AvailabilityView window : windows) {
                if (!window.active() || window.dayOfWeek() != day.getDayOfWeek().getValue()
                        || day.isBefore(window.validFrom())
                        || (window.validUntil() != null && day.isAfter(window.validUntil()))) continue;
                boolean busy = false;
                for (BusyAppointment appointment : busyAppointments) {
                    if (appointment.date().equals(day) && appointment.startTime().isBefore(window.startTime())
                            && appointment.endTime().isAfter(window.startTime())) {
                        busy = true;
                        break;
                    }
                }
                if (!busy && day.atTime(window.startTime()).atZone(SCHOOL_ZONE)
                        .isAfter(java.time.ZonedDateTime.now(SCHOOL_ZONE))) return day;
            }
        }
        return null;
    }

    private record BusyAppointment(LocalDate date, LocalTime startTime, LocalTime endTime) {
    }

    private AvailabilityView availability(ResultSet rs) throws SQLException {
        java.sql.Date until = rs.getDate("VigenteHasta");
        return new AvailabilityView(rs.getInt("IdDisponibilidad"), rs.getInt("IdDocente"),
                rs.getInt("DiaSemana"), rs.getTime("HoraInicio").toLocalTime(),
                rs.getTime("HoraFin").toLocalTime(), rs.getDate("VigenteDesde").toLocalDate(),
                until == null ? null : until.toLocalDate(), rs.getInt("DuracionMinutos"),
                rs.getBoolean("Activo"));
    }

    private void requireTeacher(int id) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM dbo.Docente WHERE IdDocente=? AND Activo=1",
                Integer.class, id) == 0) {
            throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el docente activo.");
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private AppointmentException badRequest(String message) {
        return new AppointmentException(HttpStatus.BAD_REQUEST, message);
    }
}
