package com.example.demo.controller;

import com.example.demo.model.LogoClinica;
import com.example.demo.service.LogoClinicaService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Logotipo da clínica nos PDFs (docs/contrato-logo-clinica.md). */
@RestController
@RequestMapping("/api/clinica/logo")
public class LogoClinicaController {

    private final LogoClinicaService service;

    public LogoClinicaController(LogoClinicaService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<byte[]> buscar() {
        LogoClinica logo = service.buscar();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(logo.getTipo())).cacheControl(CacheControl.noCache().cachePrivate())
                .body(logo.getDados());
    }

    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<LogoClinicaService.Resumo> salvar(@RequestParam(value = "arquivo", required = false) MultipartFile arquivo) {
        return ResponseEntity.ok(service.salvar(arquivo));
    }

    @DeleteMapping
    public ResponseEntity<Void> remover() {
        service.remover();
        return ResponseEntity.noContent().build();
    }
}
