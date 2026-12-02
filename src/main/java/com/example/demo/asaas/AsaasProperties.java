package com.example.demo.asaas;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Chave vazia desliga a integração (dev e testes sobem sem rede). Os segredos vêm só do ambiente. */
@Component
public class AsaasProperties {

    private final String apiKey;
    private final String baseUrl;
    private final String webhookToken;
    private final String userAgent;

    public AsaasProperties(
            @Value("${asaas.api-key:}") String apiKey,
            @Value("${asaas.base-url:https://api-sandbox.asaas.com/v3}") String baseUrl,
            @Value("${asaas.webhook-token:}") String webhookToken,
            @Value("${asaas.user-agent:Bokka/1.0}") String userAgent) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.webhookToken = webhookToken == null ? "" : webhookToken.trim();
        this.userAgent = userAgent;
    }

    public String apiKey() { return apiKey; }
    public String baseUrl() { return baseUrl; }
    public String webhookToken() { return webhookToken; }
    public String userAgent() { return userAgent; }

    public boolean habilitado() {
        return !apiKey.isEmpty();
    }

    @Override
    public String toString() {
        return "AsaasProperties[baseUrl=" + baseUrl + ", habilitado=" + habilitado() + "]";
    }
}
