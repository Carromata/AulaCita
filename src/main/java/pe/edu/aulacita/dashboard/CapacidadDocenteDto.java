package pe.edu.aulacita.dashboard;

public record CapacidadDocenteDto(
        String docenteId,
        String nombre,
        long citasSemana,
        int capacidad,
        int segmentosOcupados) {
}
