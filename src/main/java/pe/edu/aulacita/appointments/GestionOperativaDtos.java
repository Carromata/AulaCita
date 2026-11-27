package pe.edu.aulacita.appointments;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalTime;

public final class GestionOperativaDtos {
    private GestionOperativaDtos() {
    }

    public record EspacioInput(@NotBlank @Size(max = 60) String nombre,
                               @NotBlank @Size(max = 60) String pabellon,
                               @NotBlank @Size(max = 20) String piso,
                               @NotBlank @Size(max = 30) String tipo,
                               @Min(1) @Max(500) Integer capacidad,
                               @NotBlank String estadoOperativo,
                               @NotNull Boolean activo,
                               @NotBlank String version) {
    }

    public record EspacioCreate(@NotBlank @Size(max = 60) String nombre,
                                @NotBlank @Size(max = 60) String pabellon,
                                @NotBlank @Size(max = 20) String piso,
                                @NotBlank @Size(max = 30) String tipo,
                                @Min(1) @Max(500) Integer capacidad,
                                @NotBlank String estadoOperativo) {
    }

    public record Espacio(int id, String nombre, String pabellon, String piso, int pisoNumero, String tipo,
                          Integer capacidad, String estadoOperativo, boolean activo, String version) {
    }

    public record JornadaInput(@NotBlank @Size(max = 80) String nombre,
                               @NotNull @Min(1) @Max(7) Integer diaSemana,
                               @NotNull LocalTime horaInicio,
                               @NotNull LocalTime horaFin,
                               @NotNull Boolean activa,
                               @NotBlank String version) {
    }

    public record JornadaCreate(@NotBlank @Size(max = 80) String nombre,
                                @NotNull @Min(1) @Max(7) Integer diaSemana,
                                @NotNull LocalTime horaInicio,
                                @NotNull LocalTime horaFin) {
    }

    public record Jornada(int id, String nombre, int diaSemana, LocalTime horaInicio,
                          LocalTime horaFin, boolean activa, String version) {
    }

    public record ReglaInput(@Min(5) @Max(240) int duracionBaseMinutos,
                             @Min(0) @Max(43200) int anticipacionMinimaMinutos,
                             @Min(0) @Max(180) int toleranciaMinutos,
                             @NotBlank String version) {
    }

    public record Regla(int duracionBaseMinutos, int anticipacionMinimaMinutos,
                        int toleranciaMinutos, String version) {
    }
}
