package pe.edu.aulacita.reports;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
public class ReportesService {
    private final JdbcTemplate jdbc;

    public ReportesService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ReportData report(LocalDate from, LocalDate to, String level) {
        if (from == null || to == null || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) > 366) {
            throw new IllegalArgumentException("El rango debe ser válido y no superar 367 días.");
        }
        String normalizedLevel = level == null || level.isBlank() ? null : level.trim().toUpperCase(Locale.ROOT);
        if (normalizedLevel != null && !List.of("INICIAL", "PRIMARIA", "SECUNDARIA").contains(normalizedLevel)) {
            throw new IllegalArgumentException("El nivel indicado no es válido.");
        }
        String levelJoin = normalizedLevel == null ? "" : " JOIN dbo.Docente filtro ON filtro.IdDocente=c.IdDocente ";
        String levelClause = normalizedLevel == null ? "" : " AND filtro.NivelOperativo=? ";
        List<Object> queryArgs = new ArrayList<>(List.of(from, to));
        if (normalizedLevel != null) queryArgs.add(normalizedLevel);

        List<StatusCount> statuses = jdbc.query("""
                SELECT ec.Nombre AS Estado,COUNT(*) AS Cantidad
                FROM dbo.Cita c JOIN dbo.EstadoCita ec ON ec.IdEstadoCita=c.IdEstadoCita
                """ + levelJoin + """
                WHERE c.Fecha BETWEEN ? AND ? AND c.Activo=1
                """ + levelClause + " GROUP BY ec.Nombre ORDER BY ec.Nombre",
                (rs, row) -> new StatusCount(rs.getString("Estado"), rs.getInt("Cantidad")),
                queryArgs.toArray());

        List<RoomUsage> rooms = jdbc.query("""
                SELECT a.IdAula,a.Nombre,COUNT(*) AS Citas,
                       COALESCE(SUM(DATEDIFF(minute,c.HoraInicio,c.HoraFin)),0) AS MinutosReservados
                FROM dbo.Cita c JOIN dbo.Docente d ON d.IdDocente=c.IdDocente
                JOIN dbo.Aula a ON a.IdAula=COALESCE(c.IdAula,d.IdAula)
                """ + levelJoin + """
                WHERE c.Fecha BETWEEN ? AND ? AND c.Activo=1
                """ + levelClause + """
                GROUP BY a.IdAula,a.Nombre ORDER BY a.Nombre
                """, (rs, row) -> new RoomUsage(rs.getInt("IdAula"), rs.getString("Nombre"),
                rs.getInt("Citas"), rs.getInt("MinutosReservados")), queryArgs.toArray());

        List<TeacherLoad> teachers = jdbc.query("""
                SELECT d.IdDocente,CONCAT(u.Nombres,' ',u.ApellidoPaterno) AS Docente,
                       COUNT(c.IdCita) AS Citas,
                       COALESCE(SUM(DATEDIFF(minute,c.HoraInicio,c.HoraFin)),0) AS Minutos
                FROM dbo.Docente d JOIN dbo.Usuario u ON u.IdUsuario=d.IdUsuario
                LEFT JOIN dbo.Cita c ON c.IdDocente=d.IdDocente AND c.Fecha BETWEEN ? AND ? AND c.Activo=1
                WHERE d.Activo=1
                """ + (normalizedLevel == null ? "" : " AND d.NivelOperativo=? ") + """
                GROUP BY d.IdDocente,u.Nombres,u.ApellidoPaterno ORDER BY Citas DESC,Docente
                """, (rs, row) -> new TeacherLoad(rs.getInt("IdDocente"), rs.getString("Docente"),
                rs.getInt("Citas"), rs.getInt("Minutos")), normalizedLevel == null
                ? new Object[]{from, to} : new Object[]{from, to, normalizedLevel});

        int total = statuses.stream().mapToInt(StatusCount::count).sum();
        int attended = countStatus(statuses, "completada", "atendida");
        int cancelled = countStatus(statuses, "cancelada", "cancelado");
        int noShow = countStatus(statuses, "no asist", "inasistencia");
        return new ReportData(from, to, normalizedLevel, total, attended, cancelled, noShow,
                statuses, rooms, teachers);
    }

    private int countStatus(List<StatusCount> items, String... fragments) {
        return items.stream().filter(item -> {
            String name = item.status().toLowerCase(Locale.ROOT);
            for (String fragment : fragments) if (name.contains(fragment)) return true;
            return false;
        }).mapToInt(StatusCount::count).sum();
    }

    public record StatusCount(String status, int count) {}
    public record RoomUsage(int roomId, String room, int appointments, int reservedMinutes) {}
    public record TeacherLoad(int teacherId, String teacher, int appointments, int reservedMinutes) {}
    public record ReportData(LocalDate from, LocalDate to, String level, int total, int attended, int cancelled,
                             int noShow, List<StatusCount> appointmentsByStatus, List<RoomUsage> roomUsage,
                             List<TeacherLoad> teacherLoad) {}
}
