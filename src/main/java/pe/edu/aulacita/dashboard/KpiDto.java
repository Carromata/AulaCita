package pe.edu.aulacita.dashboard;

import java.util.List;

public record KpiDto(String id, String titulo, long valor, Double porcentaje, List<Integer> serie) {
}
