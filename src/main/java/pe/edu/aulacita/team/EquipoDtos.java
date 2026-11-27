package pe.edu.aulacita.team;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import pe.edu.aulacita.appointments.AppointmentDtos;
import pe.edu.aulacita.school.SchoolDtos;

import java.time.LocalDate;
import java.util.List;

public final class EquipoDtos {
    private EquipoDtos() {
    }

    public record MemberInput(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 12, max = 72) String password,
            @NotBlank @Size(max = 80) String firstName,
            @NotBlank @Size(max = 60) String lastName,
            @Size(max = 60) String motherLastName,
            @NotBlank @Pattern(regexp = "Administrador|Secretaria|Director|Coordinador|Docente|Apoderado") String role,
            @Size(max = 30) String phone,
            @Size(max = 20) String documentType,
            @Size(max = 30) String documentNumber,
            String level,
            @Size(max = 80) String area,
            Integer roomId) {
    }

    public record MemberUpdate(
            @NotBlank @Size(max = 80) String firstName,
            @NotBlank @Size(max = 60) String lastName,
            @Size(max = 60) String motherLastName,
            @NotBlank @Pattern(regexp = "Administrador|Secretaria|Director|Coordinador|Docente|Apoderado") String role,
            @NotNull Boolean active,
            @Size(max = 30) String phone,
            @Size(max = 20) String documentType,
            @Size(max = 30) String documentNumber,
            String level,
            @Size(max = 80) String area,
            Integer roomId) {
    }

    public record Member(int id, Integer teacherId, String email, String name, String firstName, String lastName,
                         String motherLastName, String role, String phone, String documentType, String documentNumber,
                         String level, String area,
                         Integer roomId, String room, boolean active, Integer weeklyAvailableMinutes,
                         Integer weeklyReservedMinutes, Integer completedAppointments,
                         Integer appointmentsToday, LocalDate nextFreeDate) {
    }

    public record Capacity(LocalDate from, LocalDate to, List<Member> members) {
    }

    public record EquipoData(List<Member> directorio, List<AppointmentDtos.AvailabilityView> disponibilidades,
                             List<AppointmentDtos.BlockView> bloqueos) {
    }

    public record MemberDetail(Member member, List<AppointmentDtos.AvailabilityView> disponibilidades) {
    }

    public record CreateMemberResponse(Member member, SchoolDtos.UserAdminView account) {
    }
}
