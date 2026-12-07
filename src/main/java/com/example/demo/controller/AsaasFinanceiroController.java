package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.ConexaoAsaasFinanceiroService;
import com.example.demo.dto.AsaasFinanceiroDTOs.ConectarRequest;
import com.example.demo.dto.AsaasFinanceiroDTOs.StatusResponse;
import com.example.demo.security.AuthContextHelper;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Conexão da conta Asaas da própria clínica (cobrança de pacientes). Só proprietário e sócio; conectar exige plano
 * Pro ou Master (trava no {@code AssinaturaFilter}). A chave nunca volta: só os 4 últimos caracteres.
 */
@RestController
@RequestMapping("/api/financeiro/asaas")
public class AsaasFinanceiroController {

    private final ConexaoAsaasFinanceiroService conexaoService;

    public AsaasFinanceiroController(ConexaoAsaasFinanceiroService conexaoService) {
        this.conexaoService = conexaoService;
    }

    @GetMapping("/status")
    public ResponseEntity<StatusResponse> status() {
        return ResponseEntity.ok(conexaoService.status(AuthContextHelper.currentUser()));
    }

    @PostMapping("/conectar")
    public ResponseEntity<StatusResponse> conectar(@RequestBody @Valid ConectarRequest pedido) {
        return ResponseEntity.ok(conexaoService.conectar(AuthContextHelper.currentUser(), pedido.apiKey()));
    }

    @PostMapping("/desconectar")
    public ResponseEntity<StatusResponse> desconectar() {
        return ResponseEntity.ok(conexaoService.desconectar(AuthContextHelper.currentUser()));
    }
}
