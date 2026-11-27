package pe.edu.aulacita.espacios;

import pe.edu.aulacita.dashboard.EspacioEstadoDto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public record MapaData(LocalDate fecha, LocalTime hora, List<EspacioEstadoDto> espacios) {
}
