package pe.edu.aulacita.reports;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import pe.edu.aulacita.reports.ReportesService.ReportData;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/reportes")
@PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DIRECTOR')")
public class ReportesRestController {
    private final ReportesService reports;

    public ReportesRestController(ReportesService reports) {
        this.reports = reports;
    }

    @GetMapping
    public ReportData report(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                             @RequestParam(required = false) String nivel) {
        return reports.report(desde, hasta, nivel);
    }

    @GetMapping("/exportar")
    public ResponseEntity<byte[]> export(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                                         @RequestParam(required = false) String nivel,
                                         @RequestParam(defaultValue = "csv") String formato) {
        ReportData data = reports.report(desde, hasta, nivel);
        boolean pdf = "pdf".equalsIgnoreCase(formato);
        if (!pdf && !"csv".equalsIgnoreCase(formato)) {
            throw new IllegalArgumentException("El formato debe ser CSV o PDF.");
        }
        byte[] body = pdf ? pdf(data) : csv(data).getBytes(StandardCharsets.UTF_8);
        String extension = pdf ? "pdf" : "csv";
        MediaType type = pdf ? MediaType.APPLICATION_PDF : new MediaType("text", "csv", StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"aulacita-reporte-" + desde + "-" + hasta + "." + extension + "\"")
                .body(body);
    }

    private String csv(ReportData report) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("Periodo desde,").append(cell(report.from().toString())).append("\r\n")
                .append("Periodo hasta,").append(cell(report.to().toString())).append("\r\n")
                .append("Nivel,").append(cell(report.level() == null ? "Todos" : report.level())).append("\r\n")
                .append("Total,").append(report.total()).append("\r\nAtendidas,").append(report.attended())
                .append("\r\nCanceladas,").append(report.cancelled()).append("\r\nNo asistidas,")
                .append(report.noShow()).append("\r\n\r\nEstado,Cantidad\r\n");
        report.appointmentsByStatus().forEach(item ->
                csv.append(cell(item.status())).append(',').append(item.count()).append("\r\n"));
        csv.append("\r\nAula,Citas,Minutos reservados\r\n");
        report.roomUsage().forEach(item -> csv.append(cell(item.room())).append(',')
                .append(item.appointments()).append(',').append(item.reservedMinutes()).append("\r\n"));
        csv.append("\r\nDocente,Citas,Minutos reservados\r\n");
        report.teacherLoad().forEach(item -> csv.append(cell(item.teacher())).append(',')
                .append(item.appointments()).append(',').append(item.reservedMinutes()).append("\r\n"));
        return csv.toString();
    }

    private String cell(String value) {
        String safe = value == null ? "" : value;
        if (safe.matches("^[\\s]*[=+@\\-].*")) safe = "'" + safe;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    private byte[] pdf(ReportData data) {
        List<String> lines = new ArrayList<>();
        lines.add("AulaCita - Reporte de analitica");
        lines.add("Periodo: " + data.from() + " a " + data.to() + " | Nivel: "
                + (data.level() == null ? "Todos" : data.level()));
        lines.add("Citas: " + data.total() + " | Atendidas: " + data.attended()
                + " | Canceladas: " + data.cancelled() + " | No asistidas: " + data.noShow());
        lines.add("");
        lines.add("Citas por estado:");
        data.appointmentsByStatus().forEach(item -> lines.add(item.status() + ": " + item.count()));
        lines.add("");
        lines.add("Ocupacion de aulas (citas / minutos reservados):");
        data.roomUsage().forEach(item -> lines.add(item.room() + ": " + item.appointments()
                + " / " + item.reservedMinutes()));
        lines.add("");
        lines.add("Carga docente (citas / minutos reservados):");
        data.teacherLoad().forEach(item -> lines.add(item.teacher() + ": " + item.appointments()
                + " / " + item.reservedMinutes()));

        List<List<String>> pages = new ArrayList<>();
        for (int start = 0; start < lines.size(); start += 48) {
            pages.add(lines.subList(start, Math.min(start + 48, lines.size())));
        }
        StringBuilder kids = new StringBuilder();
        List<byte[]> objects = new ArrayList<>();
        objects.add(bytes("<< /Type /Catalog /Pages 2 0 R >>"));
        objects.add(null);
        objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"));
        for (int i = 0; i < pages.size(); i++) {
            int pageId = 4 + i * 2;
            int streamId = pageId + 1;
            kids.append(pageId).append(" 0 R ");
            objects.add(bytes("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 842] "
                    + "/Resources << /Font << /F1 3 0 R >> >> /Contents " + streamId + " 0 R >>"));
            objects.add(streamObject(pdfPageContent(pages.get(i))));
        }
        objects.set(1, bytes("<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        write(output, "%PDF-1.4\n");
        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < objects.size(); i++) {
            offsets.add(output.size());
            write(output, (i + 1) + " 0 obj\n");
            output.writeBytes(objects.get(i));
            write(output, "\nendobj\n");
        }
        int xref = output.size();
        write(output, "xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
        for (int offset : offsets) write(output, String.format("%010d 00000 n \n", offset));
        write(output, "trailer\n<< /Size " + (objects.size() + 1) + " /Root 1 0 R >>\nstartxref\n"
                + xref + "\n%%EOF");
        return output.toByteArray();
    }

    private String pdfEscape(String line) {
        return line.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)");
    }

    private byte[] pdfPageContent(List<String> lines) {
        StringBuilder content = new StringBuilder("BT\n/F1 10 Tf\n50 790 Td\n14 TL\n");
        for (String line : lines) content.append('(').append(pdfEscape(line)).append(") Tj\nT*\n");
        content.append("ET");
        return content.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private byte[] streamObject(byte[] stream) {
        ByteArrayOutputStream object = new ByteArrayOutputStream();
        write(object, "<< /Length " + stream.length + " >>\nstream\n");
        object.writeBytes(stream);
        write(object, "\nendstream");
        return object.toByteArray();
    }

    private byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.ISO_8859_1);
    }

    private void write(ByteArrayOutputStream output, String value) {
        output.writeBytes(bytes(value));
    }
}
