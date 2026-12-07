package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.ConexaoAsaasFinanceiroService;
import com.example.demo.service.RateLimitService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/**
 * Eventos da conta Asaas de cada clínica. Separado do webhook da assinatura do Bokka ({@code /api/public/webhooks/asaas}).
 * Público (o Asaas não tem JWT): autenticado pelo token próprio da clínica no cabeçalho {@code asaas-access-token}.
 * Token errado e clínica sem conexão respondem igual (401).
 *
 * <p>Por enquanto só autentica e responde 200, sem processar: a baixa de cobranças entra no próximo incremento.
 */
@Hidden
@RestController
@RequestMapping("/api/public/webhooks/asaas-financeiro")
public class AsaasFinanceiroWebhookController {

    private static final Logger log = LoggerFactory.getLogger(AsaasFinanceiroWebhookController.class);
    private static final int MAX_POR_IP_E_CLINICA = 300;
    /** Folgado de propósito: os webhooks de todas as clínicas saem dos mesmos IPs do Asaas. */
    private static final int MAX_POR_IP = 3000;
    /** O Asaas nunca erra o token: falha repetida é alguém varrendo clinicaId ou chutando token. */
    private static final int MAX_FALHAS_POR_IP = 60;
    private static final Duration JANELA = Duration.ofMinutes(1);

    private final ConexaoAsaasFinanceiroService conexaoService;
    private final RateLimitService rateLimitService;

    public AsaasFinanceiroWebhookController(ConexaoAsaasFinanceiroService conexaoService, RateLimitService rateLimitService) {
        this.conexaoService = conexaoService;
        this.rateLimitService = rateLimitService;
    }

    @PostMapping("/{clinicaId}")
    public ResponseEntity<Map<String, Object>> receber(
            @PathVariable String clinicaId,
            @RequestHeader(value = "asaas-access-token", required = false) String token,
            @RequestBody(required = false) String corpo,
            HttpServletRequest request) {

        String ip = request.getRemoteAddr();
        String chaveFalhas = "asaas-financeiro-webhook:falhas:" + ip;
        if (rateLimitService.atingiuLimite(chaveFalhas, MAX_FALHAS_POR_IP, JANELA)
                || !rateLimitService.registrarSePermitido("asaas-financeiro-webhook:ip:" + ip, MAX_POR_IP, JANELA)
                || !rateLimitService.registrarSePermitido("asaas-financeiro-webhook:" + ip + ":" + clinicaId,
                        MAX_POR_IP_E_CLINICA, JANELA)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        if (!conexaoService.webhookDisponivel()) {
            log.warn("Webhook Asaas de clínica recusado: ASAAS_CLIENTES_ENCRYPTION_KEY não configurada no servidor.");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        if (!conexaoService.webhookAutentico(clinicaId, token)) {
            rateLimitService.registrar(chaveFalhas, JANELA);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        // TODO próximo incremento: gravar o evento (idempotente por clínica + id) e dar baixa na cobrança.
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
