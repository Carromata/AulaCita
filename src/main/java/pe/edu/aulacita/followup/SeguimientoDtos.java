package pe.edu.aulacita.followup;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public final class SeguimientoDtos {
    private SeguimientoDtos() {
    }

    public record SeguimientoData(List<Column> columnas, List<CitaSeguimiento> terminales,
                                  List<CasoDto> casos, int casosAbiertos) {
    }

    public record Column(String codigo, String titulo, int total, List<CitaSeguimiento> items,
                         String nextCursor) {
    }

    public record SeguimientoPage(List<CitaSeguimiento> items, int total, String nextCursor) {
    }

    public record CitaSeguimiento(String id, String codigo, String estudiante, String docente,
                                  LocalDate fecha, LocalTime horaInicio, LocalTime horaFin, String modalidad,
                                  String estado, String estadoKanban, String version,
                                  boolean puedeCambiarEstado) {
    }

    public record CasoInput(@NotNull Integer estudianteId, Integer responsableId,
                            @NotBlank @Size(max = 160) String titulo, LocalDate fechaLimite,
                            @Size(max = 20) List<String> citaIds, String version) {
    }

    public record CasoDto(String id, int estudianteId, String estudiante, String responsableId,
                          String responsable, String titulo, String estado, LocalDate fechaLimite,
                          List<String> citaIds, String version, List<String> accionesPermitidas) {
    }

    public record EstudianteOption(int id, String nombre) {
    }

    public record NotaInput(@NotBlank @Size(max = 2000) String texto, @NotBlank String visibilidad) {
    }

    public record NotaDto(String id, String casoId, String texto, String visibilidad,
                          String autor, String fechaRegistro) {
    }

    public record CierreInput(@NotBlank @Size(max = 500) String motivo, @NotBlank String version) {
    }

    public record CierreDto(String id, String estado, String version) {
    }
}
