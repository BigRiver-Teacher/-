package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.dto.ReportRequest;
import com.example.elderly.service.reports.AdminReports;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@RestController
@RequestMapping("/api/reports")
@RequireRole({"admin","staff"})
@RequiredArgsConstructor
public class ReportController {
    private final AdminReports reports;

    @PostMapping("/{kind}")
    public void export(@PathVariable String kind, @RequestBody ReportRequest request, HttpServletResponse response) throws IOException {
        var spec=AdminReports.spec(kind);
        Path target=Files.createTempFile("zx-report-",spec.pdf()?".pdf":".xlsx");
        try {
            reports.generate(kind,request,target);
            String file=spec.title()+"_"+LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))+(spec.pdf()?".pdf":".xlsx");
            response.setContentType(spec.pdf()?"application/pdf":"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            response.setHeader("Cache-Control","private, no-store");
            response.setHeader("Content-Disposition",ContentDisposition.attachment().filename(file,StandardCharsets.UTF_8).build().toString());
            response.setContentLengthLong(Files.size(target));
            Files.copy(target,response.getOutputStream());
        } finally {
            Files.deleteIfExists(target);
        }
    }
}
