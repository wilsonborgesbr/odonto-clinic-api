package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.CobrancaPacienteService;
import com.example.demo.dto.CobrancaAsaasDTOs.CobrancaResponse;
import com.example.demo.dto.CobrancaAsaasDTOs.GerarCobrancaRequest;
import com.example.demo.security.AuthContextHelper;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Cobrança Pix ou boleto de uma conta a receber pela conta Asaas da clínica (permissão do financeiro). */
@RestController
@RequestMapping("/api/financeiro/asaas/cobrancas")
public class AsaasCobrancaController {

    private final CobrancaPacienteService service;

    public AsaasCobrancaController(CobrancaPacienteService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<CobrancaResponse> gerar(@Valid @RequestBody GerarCobrancaRequest req) {
        return ResponseEntity.ok(service.gerar(AuthContextHelper.currentUser(), req));
    }

    @GetMapping("/conta/{contaReceberId}")
    public ResponseEntity<CobrancaResponse> consultar(@PathVariable String contaReceberId) {
        return ResponseEntity.ok(service.consultar(AuthContextHelper.currentUser(), contaReceberId));
    }
}
