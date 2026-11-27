package pe.edu.aulacita.map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import pe.edu.aulacita.appointments.AppointmentException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static pe.edu.aulacita.map.MapDtos.*;

@Service
public class MapService {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");
    private final JdbcTemplate jdbc;

    public MapService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public MapView map() {
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        LocalTime now = LocalTime.now(SCHOOL_ZONE);
        LocalDateTime nowDateTime = LocalDateTime.now(SCHOOL_ZONE);

        List<RoomRow> rooms = jdbc.query("""
                SELECT a.IdAula, a.Nombre, a.Piso, a.Tipo, a.Capacidad,
                       d.IdDocente, NULLIF(LTRIM(RTRIM(CONCAT(ud.Nombres, ' ', ud.ApellidoPaterno))), '') AS Docente
                FROM dbo.Aula a
                OUTER APPLY (
                    SELECT TOP 1 d2.IdDocente, d2.IdUsuario
                    FROM dbo.Docente d2
                    WHERE d2.IdAula = a.IdAula AND d2.Activo = 1
                    ORDER BY (SELECT COUNT(*) FROM dbo.Cita c
                              WHERE c.IdDocente = d2.IdDocente AND c.Fecha = ? AND c.Activo = 1) DESC,
                             d2.IdDocente
                ) d
                LEFT JOIN dbo.Usuario ud ON ud.IdUsuario = d.IdUsuario AND ud.Activo = 1
                WHERE a.Activo = 1
                ORDER BY a.Piso, a.Nombre
                """, (rs, row) -> new RoomRow(rs.getInt(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getObject(5, Integer.class),
                rs.getObject(6, Integer.class), rs.getString(7)), today);

        List<ApptRow> appointments = jdbc.query("""
                SELECT c.IdCita, c.CodigoCita, c.HoraInicio, c.HoraFin, ec.Nombre AS Estado,
                       c.Modalidad, c.Motivo, c.VersionFila,
                       CONCAT(e.Nombres, ' ', e.ApellidoPaterno, COALESCE(' ' + e.ApellidoMaterno, '')) AS Estudiante,
                       CONCAT(ud.Nombres, ' ', ud.ApellidoPaterno) AS Docente,
                       COALESCE(c.IdAula, d.IdAula) AS IdAula
                FROM dbo.Cita c
                JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                JOIN dbo.Estudiante e ON e.IdEstudiante = ea.IdEstudiante
                JOIN dbo.Docente d ON d.IdDocente = c.IdDocente
                JOIN dbo.Usuario ud ON ud.IdUsuario = d.IdUsuario
                WHERE c.Fecha = ? AND c.Activo = 1
                ORDER BY c.HoraInicio
                """, (rs, row) -> new ApptRow(rs.getInt(1), rs.getString(2),
                rs.getObject(3, LocalTime.class), rs.getObject(4, LocalTime.class),
                rs.getString(5), rs.getString(6), rs.getString(7),
                Base64.getEncoder().encodeToString(rs.getBytes(8)),
                rs.getString(9), rs.getString(10), (Integer) rs.getObject(11)), today);

        Set<Integer> blockedTeachers = new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT IdDocente FROM dbo.BloqueoDocente
                WHERE Inicio < ? AND Fin > ?
                """, Integer.class, nowDateTime, nowDateTime));

        Map<Integer, List<ApptRow>> byRoom = new HashMap<>();
        for (ApptRow appt : appointments) {
            if (appt.aulaId() != null) {
                byRoom.computeIfAbsent(appt.aulaId(), k -> new ArrayList<>()).add(appt);
            }
        }

        List<RoomView> views = new ArrayList<>();
        for (RoomRow room : rooms) {
            List<ApptRow> roomAppts = byRoom.getOrDefault(room.id(), List.of());
            boolean occupiedNow = roomAppts.stream().anyMatch(appt ->
                    Set.of("Pendiente", "Confirmada").contains(appt.status())
                            && !appt.startTime().isAfter(now) && appt.endTime().isAfter(now));
            boolean blockedNow = room.teacherId() != null && blockedTeachers.contains(room.teacherId())
                    && !occupiedNow;
            String state = occupiedNow ? "OCUPADA" : blockedNow ? "BLOQUEADA" : "LIBRE";
            List<RoomAppointment> mapped = roomAppts.stream()
                    .map(appt -> new RoomAppointment(appt.id(), appt.code(), appt.startTime(),
                            appt.endTime(), appt.status(), appt.modality(), appt.student(),
                            appt.teacher(), appt.reason(), appt.version()))
                    .toList();
            views.add(new RoomView(room.id(), room.name(), room.floor(), room.type(), room.capacity(),
                    room.teacherId(), room.teacherName(), state, mapped));
        }
        return new MapView(views, nowDateTime.toString());
    }

    private record RoomRow(int id, String name, String floor, String type, Integer capacity,
                           Integer teacherId, String teacherName) {
    }

    private record ApptRow(int id, String code, LocalTime startTime, LocalTime endTime, String status,
                           String modality, String reason, String version, String student,
                           String teacher, Integer aulaId) {
    }
}
