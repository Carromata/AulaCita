package pe.edu.aulacita.planner;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public final class PlanificadorDtos {
    private PlanificadorDtos() {
    }

    public record PlanificadorData(LocalDate desde, LocalDate hasta, int pasoMinutos,
                                   List<PlanDay> dias, List<TeacherCapacity> docentesConEspacio,
                                   List<TeacherLane> docentes, List<AppointmentBlock> citas) {
    }

    public record PlanDay(LocalDate fecha, List<AppointmentBlock> citas,
                          int minutosDisponibles, int minutosReservados) {
    }

    public record TeacherLane(int id, String nombre) {
    }

    public record TeacherCapacity(int docenteId, String docente,
                                  int minutosDisponibles, int minutosReservados) {
    }

    public record AppointmentBlock(String id, String codigo, int docenteId, String docente,
                                   String estudiante, String nivel, String area, LocalDate fecha,
                                   LocalTime horaInicio, LocalTime horaFin, String modalidad,
                                   String estado, String version) {
    }

    public record FreeTeacher(int docenteId, String docente, List<Slot> huecos) {
    }

    public record Slot(LocalTime horaInicio, LocalTime horaFin) {
    }

    public record SimulationRequest(
            @NotBlank String citaId,
            @NotNull LocalDate fechaDestino,
            @NotNull LocalTime horaInicioDestino,
            @NotBlank String modo,
            @NotBlank String version,
            @Size(max = 20) List<String> citaIds) {
    }

    public record TimeRange(LocalDate fecha, LocalTime horaInicio, LocalTime horaFin) {
    }

    public record Movement(String citaId, String version, TimeRange origen, TimeRange destino) {
    }

    public record ReschedulePlan(String planId, String expiraEn, boolean requiereConfirmacion,
                                 List<Movement> movimientos, List<String> advertencias) {
    }

    public record CommitRequest(@NotBlank String planId, boolean confirmado) {
    }

    public record PlanificadorHuecos(LocalDate fecha, int duracionMinutos,
                                     List<FreeTeacher> docentes) {
    }
}
