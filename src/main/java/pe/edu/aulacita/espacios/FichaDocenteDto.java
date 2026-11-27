package pe.edu.aulacita.espacios;

import pe.edu.aulacita.dashboard.CitaCardDto;

import java.util.List;

public record FichaDocenteDto(
        String id,
        String nombre,
        String espacioId,
        String espacio,
        Integer capacidad,
        List<CitaCardDto> citas,
        List<String> accionesPermitidas) {
}
