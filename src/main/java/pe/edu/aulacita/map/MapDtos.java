package pe.edu.aulacita.map;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public final class MapDtos {
    private MapDtos() {
    }

    public record RoomAppointment(int id, String code, LocalTime startTime, LocalTime endTime,
                                  String status, String modality, String student, String teacher,
                                  String reason, String version) {
    }

    public record RoomView(int id, String name, String floor, String type, Integer capacity,
                           Integer teacherId, String teacherName, String state,
                           List<RoomAppointment> appointments) {
    }

    public record MapView(List<RoomView> rooms, String generatedAt) {
    }
}
