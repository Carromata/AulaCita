package pe.edu.aulacita.web;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.aulacita.appointments.AppointmentApiController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1")
public class SearchController {
    private final JdbcTemplate jdbc;

    public SearchController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/buscar")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
    public AppointmentApiController.ApiResponse<Map<String, Object>> search(
            @AuthenticationPrincipal UserDetails user, @RequestParam String q) {
        String trimmed = q == null ? "" : q.trim();
        if (trimmed.length() > 120) {
            throw new pe.edu.aulacita.appointments.AppointmentException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "El término de búsqueda no puede superar 120 caracteres.");
        }
        String term = "%" + trimmed + "%";
        String role = user.getAuthorities().stream()
                .map(a -> a.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst().orElse("");
        List<Map<String, Object>> groups = new ArrayList<>();

        if (Set.of("ADMINISTRADOR", "SUPERADMINISTRADOR").contains(role)) {
            List<Map<String, Object>> teachers = jdbc.queryForList("""
                SELECT TOP 5 d.IdDocente AS Id,
                       CONCAT(ud.Nombres, ' ', ud.ApellidoPaterno) AS Nombre,
                       ud.Correo AS Detalle
                FROM dbo.Docente d
                JOIN dbo.Usuario ud ON ud.IdUsuario = d.IdUsuario
                WHERE d.Activo = 1 AND ud.Activo = 1
                  AND (ud.Nombres LIKE ? OR ud.ApellidoPaterno LIKE ? OR ud.Correo LIKE ?)
                ORDER BY Nombre
                    """, term, term, term);
            if (!teachers.isEmpty()) {
                groups.add(group("Docentes", "👩‍🏫", teachers, "/equipo"));
            }
        }

        if (Set.of("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA").contains(role)) {
            List<Map<String, Object>> students = jdbc.queryForList("""
                SELECT TOP 5 e.IdEstudiante AS Id,
                       CONCAT(e.Nombres, ' ', e.ApellidoPaterno, COALESCE(' ' + e.ApellidoMaterno, '')) AS Nombre,
                       CONCAT(g.Nivel, ' ', g.Grado, ' ', g.Seccion) AS Detalle
                FROM dbo.Estudiante e
                JOIN dbo.GradoSeccion g ON g.IdGradoSeccion = e.IdGradoSeccion
                WHERE e.Activo = 1
                  AND (e.Nombres LIKE ? OR e.ApellidoPaterno LIKE ? OR e.Dni LIKE ?)
                ORDER BY Nombre
                    """, term, term, term);
            if (!students.isEmpty()) {
                groups.add(group("Estudiantes", "🎒", students, "/gestion"));
            }

            List<Map<String, Object>> guardians = jdbc.queryForList("""
                SELECT TOP 5 a.IdApoderado AS Id,
                       CONCAT(u.Nombres, ' ', u.ApellidoPaterno) AS Nombre,
                       u.Correo AS Detalle
                FROM dbo.Apoderado a
                JOIN dbo.Usuario u ON u.IdUsuario = a.IdUsuario
                WHERE a.Activo = 1 AND u.Activo = 1
                  AND (u.Nombres LIKE ? OR u.ApellidoPaterno LIKE ? OR u.Correo LIKE ?)
                ORDER BY Nombre
                    """, term, term, term);
            if (!guardians.isEmpty()) {
                groups.add(group("Apoderados", "👪", guardians, "/gestion"));
            }
        }

        String citaSql = """
                SELECT TOP 5 c.IdCita AS Id, c.CodigoCita AS Codigo,
                       CONCAT(e.Nombres, ' ', e.ApellidoPaterno) AS Estudiante,
                       CONCAT(ud.Nombres, ' ', ud.ApellidoPaterno) AS Docente,
                       CONVERT(varchar(10), c.Fecha, 23) AS Fecha
                FROM dbo.Cita c
                JOIN dbo.EstudianteApoderado ea ON ea.IdEstudianteApoderado = c.IdEstudianteApoderado
                JOIN dbo.Estudiante e ON e.IdEstudiante = ea.IdEstudiante
                JOIN dbo.Docente d ON d.IdDocente = c.IdDocente
                JOIN dbo.Usuario ud ON ud.IdUsuario = d.IdUsuario
                WHERE c.Activo = 1
                  AND (c.CodigoCita LIKE ? OR e.Nombres LIKE ? OR e.ApellidoPaterno LIKE ?
                       OR ud.Nombres LIKE ? OR ud.ApellidoPaterno LIKE ?)
                """;
        List<Object> citaArgs = new ArrayList<>(List.of(term, term, term, term, term));
        if ("APODERADO".equals(role)) {
            citaSql += """
                     AND EXISTS (SELECT 1 FROM dbo.Apoderado a JOIN dbo.Usuario ua ON ua.IdUsuario = a.IdUsuario
                                 WHERE a.IdApoderado = ea.IdApoderado AND ua.Correo = ?)
                    """;
            citaArgs.add(user.getUsername());
        } else if ("DOCENTE".equals(role)) {
            citaSql += """
                     AND EXISTS (SELECT 1 FROM dbo.Docente dd JOIN dbo.Usuario uu ON uu.IdUsuario = dd.IdUsuario
                                 WHERE dd.IdDocente = c.IdDocente AND uu.Correo = ?)
                    """;
            citaArgs.add(user.getUsername());
        }
        citaSql += " ORDER BY c.Fecha DESC, c.HoraInicio DESC";
        List<Map<String, Object>> citas = jdbc.queryForList(citaSql, citaArgs.toArray());
        if (!citas.isEmpty()) {
            List<Map<String, Object>> items = citas.stream().map(row -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", row.get("Id"));
                item.put("title", row.get("Codigo") + " · " + row.get("Estudiante"));
                item.put("sub", row.get("Docente") + " · " + row.get("Fecha"));
                item.put("href", "/citas");
                return item;
            }).toList();
            groups.add(Map.of("label", "Citas", "icon", "📅", "items", items));
        }

        return AppointmentApiController.ApiResponse.of(Map.of("groups", groups));
    }

    private Map<String, Object> group(String label, String icon, List<Map<String, Object>> rows, String href) {
        List<Map<String, Object>> items = rows.stream().map(row -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("Id"));
            item.put("title", row.get("Nombre"));
            item.put("sub", row.get("Detalle") == null ? "" : row.get("Detalle"));
            item.put("href", href);
            return item;
        }).toList();
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("label", label);
        group.put("icon", icon);
        group.put("items", items);
        return group;
    }
}
