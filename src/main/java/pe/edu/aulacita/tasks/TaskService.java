package pe.edu.aulacita.tasks;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.aulacita.appointments.AppointmentException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static pe.edu.aulacita.tasks.TaskDtos.*;

@Service
public class TaskService {
    private static final Set<String> STATUSES = Set.of("Por iniciar", "En proceso", "Por revisar", "Completado");
    private static final Set<String> STAFF = Set.of("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA");
    private final JdbcTemplate jdbc;

    public TaskService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<TaskView> list(String email, String role) {
        requireAllowedRole(role);
        String sql = """
                SELECT IdTarea, Titulo, Descripcion, Estado, Prioridad, FechaVencimiento,
                       IdCita, FechaCreacion
                FROM dbo.Tarea
                WHERE Activo = 1
                """;
        List<Object> args = new java.util.ArrayList<>();
        if (!STAFF.contains(role)) {
            sql += " AND CreadoPorIdUsuario = ?";
            args.add(userId(email));
        }
        sql += " ORDER BY CASE WHEN FechaVencimiento IS NULL THEN 1 ELSE 0 END, FechaVencimiento, FechaCreacion DESC";
        return jdbc.query(sql, (rs, row) -> new TaskView(rs.getInt(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getInt(5), rs.getObject(6, LocalDate.class),
                (Integer) rs.getObject(7), rs.getTimestamp(8).toInstant().toString()), args.toArray());
    }

    @Transactional
    public TaskView create(String email, String role, TaskUpsertRequest request) {
        requireAllowedRole(role);
        String status = normalizeStatus(request.status());
        int priority = request.priority() == null ? 2 : request.priority();
        int id = jdbc.queryForObject("""
                INSERT INTO dbo.Tarea (Titulo, Descripcion, Estado, Prioridad, FechaVencimiento, CreadoPorIdUsuario)
                OUTPUT INSERTED.IdTarea
                VALUES (?, ?, ?, ?, ?, ?)
                """, Integer.class, request.title().trim(), blankToNull(request.description()),
                status, priority, request.dueDate(), userId(email));
        return require(id);
    }

    @Transactional
    public TaskView update(String email, String role, int id, TaskUpsertRequest request) {
        requireAllowedRole(role);
        ensureManageable(email, role, id);
        String status = normalizeStatus(request.status());
        int priority = request.priority() == null ? 2 : request.priority();
        int changed = jdbc.update("""
                UPDATE dbo.Tarea
                SET Titulo = ?, Descripcion = ?, Estado = ?, Prioridad = ?, FechaVencimiento = ?,
                    FechaActualizacion = SYSUTCDATETIME()
                WHERE IdTarea = ? AND Activo = 1
                """, request.title().trim(), blankToNull(request.description()), status, priority,
                request.dueDate(), id);
        if (changed != 1) {
            throw new AppointmentException(HttpStatus.NOT_FOUND, "La tarea no existe.");
        }
        return require(id);
    }

    @Transactional
    public void delete(String email, String role, int id) {
        requireAllowedRole(role);
        ensureManageable(email, role, id);
        jdbc.update("UPDATE dbo.Tarea SET Activo = 0, FechaActualizacion = SYSUTCDATETIME() WHERE IdTarea = ?", id);
    }

    private void ensureManageable(String email, String role, int id) {
        Integer creator = jdbc.query("""
                SELECT CreadoPorIdUsuario FROM dbo.Tarea WHERE IdTarea = ? AND Activo = 1
                """, rs -> rs.next() ? rs.getInt(1) : null, id);
        if (creator == null) {
            throw new AppointmentException(HttpStatus.NOT_FOUND, "La tarea no existe.");
        }

        if (!STAFF.contains(role) && creator != userId(email)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "Solo el creador o el personal puede modificarla.");
        }
    }

    private void requireAllowedRole(String role) {
        if (!STAFF.contains(role) && !"DOCENTE".equals(role)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "No tiene permiso para gestionar tareas.");
        }
    }

    private TaskView require(int id) {
        return jdbc.query("""
                SELECT IdTarea, Titulo, Descripcion, Estado, Prioridad, FechaVencimiento,
                       IdCita, FechaCreacion
                FROM dbo.Tarea WHERE IdTarea = ?
                """, rs -> rs.next() ? new TaskView(rs.getInt(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getInt(5), rs.getObject(6, LocalDate.class),
                (Integer) rs.getObject(7), rs.getTimestamp(8).toInstant().toString()) : null, id);
    }

    private String normalizeStatus(String status) {
        String value = status == null ? "Por iniciar" : status.trim();
        if (!STATUSES.contains(value)) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Estado de tarea no válido.");
        }
        return value;
    }

    private int userId(String email) {
        Integer id = jdbc.query("""
                SELECT IdUsuario FROM dbo.Usuario WHERE Correo = ? AND Activo = 1
                """, rs -> rs.next() ? rs.getInt(1) : null, email);
        if (id == null) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "La cuenta no está disponible.");
        }
        return id;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
