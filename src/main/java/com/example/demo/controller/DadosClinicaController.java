package com.example.demo.controller;

import com.example.demo.dto.ClinicaDTOs;
import com.example.demo.service.DadosClinicaService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dados da clínica (docs/contrato-perfil-clinica.md). */
@RestController
@RequestMapping("/api/clinica/dados")
public class DadosClinicaController {

    private final DadosClinicaService service;

    public DadosClinicaController(DadosClinicaService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ClinicaDTOs.DadosClinica> consultar() {
        return ResponseEntity.ok(service.consultar());
    }

    @PutMapping
    public ResponseEntity<ClinicaDTOs.DadosClinica> alterar(@RequestBody(required = false) @Valid ClinicaDTOs.AlterarDados pedido) {
        return ResponseEntity.ok(service.alterar(pedido));
    }
}
