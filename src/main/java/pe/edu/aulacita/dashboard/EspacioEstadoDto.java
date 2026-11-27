package pe.edu.aulacita.dashboard;

public record EspacioEstadoDto(
        String id,
        String nombre,
        String piso,
        int pisoNumero,
        String pabellon,
        Integer posX,
        Integer posY,
        String tipo,
        Integer capacidad,
        String docenteId,
        String docente,
        String estado) {
}
