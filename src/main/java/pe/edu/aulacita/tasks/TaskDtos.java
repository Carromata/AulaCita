package pe.edu.aulacita.tasks;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public final class TaskDtos {
    private TaskDtos() {
    }

    public record TaskView(int id, String title, String description, String status, int priority,
                           LocalDate dueDate, Integer appointmentId, String createdAt) {
    }

    public record TaskUpsertRequest(
            @NotBlank @Size(max = 160) String title,
            @Size(max = 1000) String description,
            @NotBlank @Size(max = 20) String status,
            @Min(0) @Max(3) Integer priority,
            LocalDate dueDate) {
    }
}
