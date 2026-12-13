package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.ConexaoAsaasFinanceiroService;
import com.example.demo.asaasfinanceiro.WebhookAsaasFinanceiroService;
import com.example.demo.service.RateLimitService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Map;

/**
 * Eventos da conta Asaas de cada clínica. Separado do webhook da assinatura do Bokka ({@code /api/public/webhooks/asaas}).
 * Público (o Asaas não tem JWT): autenticado pelo token próprio da clínica no cabeçalho {@code asaas-access-token}.
 * Token errado e clínica sem conexão respondem igual (401). Depois de autenticado, o evento é processado na hora
 * ({@link WebhookAsaasFinanceiroService}): 200 quando gravado (inclusive ignorado ou com erro registrado, para não
 * travar a fila da clínica no Asaas), 409 se a mesma entrega ainda está em andamento e 500 só em falha de banco.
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

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ConexaoAsaasFinanceiroService conexaoService;
    private final WebhookAsaasFinanceiroService webhookService;
    private final RateLimitService rateLimitService;

    public AsaasFinanceiroWebhookController(ConexaoAsaasFinanceiroService conexaoService,
                                            WebhookAsaasFinanceiroService webhookService, RateLimitService rateLimitService) {
        this.conexaoService = conexaoService;
        this.webhookService = webhookService;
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

        JsonNode json;
        try {
            json = corpo == null ? null : JSON.readTree(corpo);
        } catch (RuntimeException e) {
            json = null;
        }
        String eventId = texto(json, "id");
        String evento = texto(json, "event");
        if (eventId == null || evento == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
        try {
            String resultado = webhookService.receber(clinicaId, eventId, evento,
                    json.get(evento.startsWith("INVOICE_") ? "invoice" : "payment"));
            if (WebhookAsaasFinanceiroService.EM_ANDAMENTO.equals(resultado)) {
                return ResponseEntity.status(HttpStatus.CONFLICT).build();
            }
        } catch (DataAccessException e) {
            log.error("Falha de banco ao gravar o evento {} do Asaas da clínica {}; o Asaas vai reenviar.", eventId, clinicaId);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private static String texto(JsonNode no, String campo) {
        if (no == null || !no.hasNonNull(campo)) {
            return null;
        }
        String valor = no.get(campo).asString();
        return valor == null || valor.isBlank() ? null : valor;
    }
}
