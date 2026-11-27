package pe.edu.aulacita.espacios;

import java.util.List;

public record FichaEspacioDto(
        String id,
        String nombre,
        String piso,
        int pisoNumero,
        String pabellon,
        String tipo,
        Integer capacidad,
        String estado,
        String docenteId,
        String docente,
        List<ActividadCitaDto> hoy,
        List<ActividadCitaDto> futuras,
        List<ActividadCitaDto> historial,
        List<String> accionesPermitidas) {
}
