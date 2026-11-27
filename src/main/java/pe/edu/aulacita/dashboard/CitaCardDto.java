package pe.edu.aulacita.dashboard;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public record CitaCardDto(
        String id,
        String codigo,
        String docenteId,
        String docente,
        String estudiante,
        String espacioId,
        String espacio,
        LocalDate fecha,
        LocalTime horaInicio,
        LocalTime horaFin,
        String modalidad,
        String estado,
        String motivo,
        String version,
        List<String> accionesPermitidas) {
}
