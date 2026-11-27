package pe.edu.aulacita.appointments;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.aulacita.appointments.GestionOperativaDtos.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class GestionOperativaService {
    private static final Set<String> ROOM_TYPES = Set.of("AULA", "SALA", "DIRECCION", "SECRETARIA", "VIRTUAL");
    private static final Set<String> ROOM_STATES = Set.of("OPERATIVO", "MANTENIMIENTO", "FUERA_SERVICIO", "OCUPADO");
    private final JdbcTemplate jdbc;

    public GestionOperativaService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Espacio> spaces() {
        return jdbc.query("""
                SELECT IdAula, Nombre, Pabellon, Piso, PisoNumero, Tipo, CAST(Capacidad AS int) AS Capacidad,
                       EstadoOperativo, Activo, VersionFila
                FROM dbo.Aula ORDER BY Pabellon, Piso, Nombre
                """, this::space);
    }

    @Transactional
    public Espacio createSpace(EspacioCreate input) {
        String type = normalize(input.tipo(), ROOM_TYPES, "Tipo de espacio no válido.");
        String state = normalize(input.estadoOperativo(), ROOM_STATES, "Estado operativo no válido.");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM dbo.Aula WHERE Nombre = ?", Integer.class,
                input.nombre().trim()) > 0) {
            throw conflict("Ya existe un espacio con ese nombre.");
        }
        Integer id = jdbc.queryForObject("""
                INSERT INTO dbo.Aula (Nombre, Pabellon, Piso, PisoNumero, Tipo, Capacidad, EstadoOperativo)
                OUTPUT INSERTED.IdAula
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, Integer.class, input.nombre().trim(), input.pabellon().trim(), input.piso().trim(),
                floorNumber(input.piso()), type, input.capacidad(), state);
        if (id == null) {
            throw new IllegalStateException("La base de datos no devolvió el identificador del espacio creado.");
        }
        return spaceById(id);
    }

    @Transactional
    public Espacio updateSpace(int id, EspacioInput input) {
        Espacio current = spaceById(id);
        String type = normalize(input.tipo(), ROOM_TYPES, "Tipo de espacio no válido.");
        String state = normalize(input.estadoOperativo(), ROOM_STATES, "Estado operativo no válido.");
        if ((!input.activo() || !"OPERATIVO".equals(state)) && hasFutureBookings(id)) {
            throw conflict("No se puede deshabilitar el espacio mientras tenga citas futuras activas.");
        }
        int changed = jdbc.update("""
                UPDATE dbo.Aula SET Nombre = ?, Pabellon = ?, Piso = ?, PisoNumero = ?, Tipo = ?, Capacidad = ?,
                    EstadoOperativo = ?, Activo = ?
                WHERE IdAula = ? AND VersionFila = ?
                """, input.nombre().trim(), input.pabellon().trim(), input.piso().trim(), floorNumber(input.piso()), type,
                input.capacidad(), state, input.activo(), id, parseVersion(input.version()));
        if (changed != 1) throw conflict("El espacio cambió. Actualice la lista e intente nuevamente.");
        return spaceById(id);
    }

    @Transactional
    public void deactivateSpace(int id, String version) {
        if (!spaceById(id).activo()) return;
        if (hasFutureBookings(id)) {
            throw conflict("No se puede deshabilitar el espacio mientras tenga citas futuras activas.");
        }
        int changed = jdbc.update("""
                UPDATE dbo.Aula SET Activo = 0, EstadoOperativo = 'FUERA_SERVICIO'
                WHERE IdAula = ? AND VersionFila = ?
                """, id, parseVersion(version));
        if (changed != 1) throw conflict("El espacio cambió. Actualice la lista e intente nuevamente.");
    }

    public List<Jornada> schedules() {
        return jdbc.query("""
                SELECT IdJornada, Nombre, DiaSemana, HoraInicio, HoraFin, Activa, VersionFila
                FROM dbo.JornadaInstitucional ORDER BY DiaSemana, HoraInicio
                """, (rs, row) -> schedule(rs));
    }

    @Transactional
    public Jornada createSchedule(JornadaCreate input) {
        validateSchedule(input.diaSemana(), input.horaInicio(), input.horaFin(), null);
        jdbc.update("""
                INSERT INTO dbo.JornadaInstitucional (Nombre, DiaSemana, HoraInicio, HoraFin)
                VALUES (?, ?, ?, ?)
                """, input.nombre().trim(), input.diaSemana(), input.horaInicio(), input.horaFin());
        int id = jdbc.queryForObject("SELECT CONVERT(int, SCOPE_IDENTITY())", Integer.class);
        return scheduleById(id);
    }

    @Transactional
    public Jornada updateSchedule(int id, JornadaInput input) {
        scheduleById(id);
        validateSchedule(input.diaSemana(), input.horaInicio(), input.horaFin(), id);
        int changed = jdbc.update("""
                UPDATE dbo.JornadaInstitucional SET Nombre = ?, DiaSemana = ?, HoraInicio = ?,
                    HoraFin = ?, Activa = ?
                WHERE IdJornada = ? AND VersionFila = ?
                """, input.nombre().trim(), input.diaSemana(), input.horaInicio(), input.horaFin(),
                input.activa(), id, parseVersion(input.version()));
        if (changed != 1) throw conflict("La jornada cambió. Actualice la lista e intente nuevamente.");
        return scheduleById(id);
    }

    @Transactional
    public void deactivateSchedule(int id, String version) {
        int changed = jdbc.update("""
                UPDATE dbo.JornadaInstitucional SET Activa = 0
                WHERE IdJornada = ? AND Activa = 1 AND VersionFila = ?
                """, id, parseVersion(version));
        if (changed == 0 && !existsSchedule(id)) {
            throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró la jornada.");
        }
        if (changed == 0) throw conflict("La jornada cambió. Actualice la lista e intente nuevamente.");
    }

    public Regla rules() {
        return jdbc.query("""
                SELECT DuracionBaseMinutos, AnticipacionMinimaMinutos, ToleranciaMinutos, VersionFila
                FROM dbo.ReglaInstitucional WHERE IdRegla = 1
                """, rs -> rs.next() ? new Regla(rs.getInt(1), rs.getInt(2), rs.getInt(3),
                encode(rs.getBytes(4))) : null);
    }

    @Transactional
    public Regla updateRules(ReglaInput input) {
        int changed = jdbc.update("""
                UPDATE dbo.ReglaInstitucional SET DuracionBaseMinutos = ?,
                    AnticipacionMinimaMinutos = ?, ToleranciaMinutos = ?
                WHERE IdRegla = 1 AND VersionFila = ?
                """, input.duracionBaseMinutos(), input.anticipacionMinimaMinutos(),
                input.toleranciaMinutos(), parseVersion(input.version()));
        if (changed != 1) throw conflict("Las reglas cambiaron. Actualice los datos e intente nuevamente.");
        return rules();
    }

    private Espacio spaceById(int id) {
        List<Espacio> rows = jdbc.query("""
                SELECT IdAula, Nombre, Pabellon, Piso, PisoNumero, Tipo, CAST(Capacidad AS int) AS Capacidad,
                       EstadoOperativo, Activo, VersionFila
                FROM dbo.Aula WHERE IdAula = ?
                """, this::space, id);
        if (rows.isEmpty()) throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró el espacio.");
        return rows.get(0);
    }

    private Espacio space(ResultSet rs, int row) throws SQLException {
        Integer capacity = (Integer) rs.getObject("Capacidad");
        return new Espacio(rs.getInt("IdAula"), rs.getString("Nombre"), rs.getString("Pabellon"),
                rs.getString("Piso"), rs.getInt("PisoNumero"), rs.getString("Tipo"), capacity, rs.getString("EstadoOperativo"),
                rs.getBoolean("Activo"), encode(rs.getBytes("VersionFila")));
    }

    private Jornada scheduleById(int id) {
        List<Jornada> rows = jdbc.query("""
                SELECT IdJornada, Nombre, DiaSemana, HoraInicio, HoraFin, Activa, VersionFila
                FROM dbo.JornadaInstitucional WHERE IdJornada = ?
                """, (rs, row) -> schedule(rs), id);
        if (rows.isEmpty()) throw new AppointmentException(HttpStatus.NOT_FOUND, "No se encontró la jornada.");
        return rows.get(0);
    }

    private Jornada schedule(ResultSet rs) throws SQLException {
        return new Jornada(rs.getInt("IdJornada"), rs.getString("Nombre"), rs.getInt("DiaSemana"),
                rs.getTime("HoraInicio").toLocalTime(), rs.getTime("HoraFin").toLocalTime(),
                rs.getBoolean("Activa"), encode(rs.getBytes("VersionFila")));
    }

    private void validateSchedule(int day, java.time.LocalTime start, java.time.LocalTime end, Integer excludeId) {
        if (!start.isBefore(end)) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "La hora de inicio debe ser anterior a la hora final.");
        }
        String overlapSql = """
                SELECT COUNT(*) FROM dbo.JornadaInstitucional
                WHERE Activa = 1 AND DiaSemana = ? AND HoraInicio < ? AND HoraFin > ?
                """;
        List<Object> args = new java.util.ArrayList<>(List.of(day, end, start));
        if (excludeId != null) {
            overlapSql += " AND IdJornada <> ?";
            args.add(excludeId);
        }
        Integer overlaps = jdbc.queryForObject(overlapSql, Integer.class, args.toArray());
        if (overlaps != null && overlaps > 0) {
            throw conflict("La jornada se superpone con otro horario institucional activo.");
        }
    }

    private boolean hasFutureBookings(int roomId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.Cita c
                JOIN dbo.EstadoCita ec ON ec.IdEstadoCita = c.IdEstadoCita
                JOIN dbo.Docente d ON d.IdDocente = c.IdDocente
                WHERE c.Activo = 1 AND c.Fecha >= ?
                  AND ec.Nombre IN (N'Pendiente', N'Confirmada')
                  AND COALESCE(c.IdAula, d.IdAula) = ?
                """, Integer.class, LocalDate.now(java.time.ZoneId.of("America/Lima")), roomId);
        return count != null && count > 0;
    }

    private boolean existsSchedule(int id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT CASE WHEN EXISTS (SELECT 1 FROM dbo.JornadaInstitucional WHERE IdJornada = ?) THEN 1 ELSE 0 END",
                Boolean.class, id));
    }

    private String normalize(String value, Set<String> allowed, String message) {
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) throw new AppointmentException(HttpStatus.BAD_REQUEST, message);
        return normalized;
    }

    private byte[] parseVersion(String value) {
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException exception) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "La versión del registro no es válida.");
        }
    }

    private String encode(byte[] version) {
        return Base64.getEncoder().encodeToString(version);
    }

    private int floorNumber(String floor) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(\\d{1,2})").matcher(floor);
        if (!matcher.find()) return 1;
        int number = Integer.parseInt(matcher.group(1));
        if (number < 1 || number > 20) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El piso debe estar entre 1 y 20.");
        }
        return number;
    }

    private AppointmentException conflict(String message) {
        return new AppointmentException(HttpStatus.CONFLICT, message);
    }
}
