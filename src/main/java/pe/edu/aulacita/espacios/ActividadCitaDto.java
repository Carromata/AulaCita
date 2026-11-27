package pe.edu.aulacita.espacios;

import java.time.LocalDate;
import java.time.LocalTime;

public record ActividadCitaDto(
        String id,
        String codigo,
        LocalDate fecha,
        LocalTime horaInicio,
        LocalTime horaFin,
        String docente,
        String apoderado,
        String estudiante,
        String estado) {
}
