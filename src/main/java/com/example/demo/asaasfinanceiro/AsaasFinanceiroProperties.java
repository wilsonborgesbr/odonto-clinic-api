package com.example.demo.asaasfinanceiro;

import com.example.demo.enums.AmbienteAsaasEnum;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Configuração do Asaas das clínicas, separada da do Bokka ({@code asaas.*}). Não guarda chave de ninguém:
 * a chave de cada clínica vem do banco, cifrada.
 */
@Component
public class AsaasFinanceiroProperties {

    private final AmbienteAsaasEnum ambiente;
    private final String webhookBaseUrl;
    private final long consultaTimeoutMs;

    public AsaasFinanceiroProperties(
            @Value("${asaas-financeiro.ambiente:SANDBOX}") AmbienteAsaasEnum ambiente,
            @Value("${asaas-financeiro.webhook-base-url:}") String webhookBaseUrl,
            @Value("${asaas-financeiro.consulta-timeout-ms:22000}") long consultaTimeoutMs) {
        this.ambiente = ambiente;
        String base = webhookBaseUrl == null ? "" : webhookBaseUrl.trim();
        this.webhookBaseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.consultaTimeoutMs = consultaTimeoutMs;
    }

    /** Todas as clínicas deste servidor usam o mesmo ambiente; a requisição nunca escolhe. */
    public AmbienteAsaasEnum ambiente() { return ambiente; }

    /** Base pública HTTPS desta API (ex.: https://api.bokka.com.br). Vazia = não dá para cadastrar o webhook. */
    public String webhookBaseUrl() { return webhookBaseUrl; }

    public long consultaTimeoutMs() { return consultaTimeoutMs; }

    public String urlWebhook(String clinicaId) {
        return webhookBaseUrl + "/api/public/webhooks/asaas-financeiro/" + clinicaId;
    }
}
