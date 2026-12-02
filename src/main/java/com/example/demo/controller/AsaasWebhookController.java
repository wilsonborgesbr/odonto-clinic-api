package com.example.demo.controller;

import com.example.demo.asaas.AsaasProperties;
import com.example.demo.service.AsaasWebhookService;
import com.example.demo.service.RateLimitService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;

/**
 * Eventos do Asaas. Público (o Asaas não tem JWT): autenticado pelo cabeçalho {@code asaas-access-token}, um segredo
 * só do webhook (nunca a chave da API). Depois de autenticado e gravado, responde sempre 200: o Asaas trata qualquer
 * outra resposta como falha e pausa a fila. Só falha de banco (500) e evento ainda em processamento por outra entrega
 * (409) recusam, para o Asaas reenviar.
 */
@Hidden
@RestController
@RequestMapping("/api/public/webhooks")
public class AsaasWebhookController {

    private static final Logger log = LoggerFactory.getLogger(AsaasWebhookController.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_POR_IP = 300;
    private static final Duration JANELA = Duration.ofMinutes(1);

    @Autowired
    private AsaasProperties props;
    @Autowired
    private AsaasWebhookService webhookService;
    @Autowired
    private RateLimitService rateLimitService;

    @PostMapping("/asaas")
    public ResponseEntity<Map<String, Object>> receber(
            @RequestHeader(value = "asaas-access-token", required = false) String token,
            @RequestBody(required = false) String corpo,
            HttpServletRequest request) {

        if (!rateLimitService.registrarSePermitido("asaas-webhook:" + request.getRemoteAddr(), MAX_POR_IP, JANELA)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        if (props.webhookToken().isEmpty()) {
            log.warn("Webhook do Asaas recusado: asaas.webhook-token não configurado no servidor.");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        if (token == null || !MessageDigest.isEqual(props.webhookToken().getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8))) {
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
            String resultado = webhookService.receber(eventId, evento, json.get("payment"), json.get("subscription"));
            if (AsaasWebhookService.EM_ANDAMENTO.equals(resultado)) {
                // Outra entrega deste evento ainda está processando: responder 200 aqui perderia o evento se ela falhar
                return ResponseEntity.status(HttpStatus.CONFLICT).build();
            }
        } catch (DataAccessException e) {
            log.error("Falha de banco ao gravar o evento {} do Asaas; o Asaas vai reenviar.", eventId, e);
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
