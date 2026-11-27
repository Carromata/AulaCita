package pe.edu.aulacita.dashboard;

import java.time.LocalDate;
import java.util.List;

public record ResumenData(
        LocalDate fecha,
        List<KpiDto> kpis,
        List<CitaCardDto> timeline,
        CitaCardDto siguienteCita,
        ProgresoDto progreso,
        List<CapacidadDocenteDto> cargaDocente,
        List<EspacioEstadoDto> mapa) {
}
