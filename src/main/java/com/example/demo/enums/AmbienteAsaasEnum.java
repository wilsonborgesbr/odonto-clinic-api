package com.example.demo.enums;

/** Ambiente da conta Asaas de uma clínica. A URL é fixa aqui: nunca vem da requisição. */
public enum AmbienteAsaasEnum {
    PRODUCAO("https://api.asaas.com/v3"),
    SANDBOX("https://api-sandbox.asaas.com/v3");

    private final String baseUrl;

    AmbienteAsaasEnum(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String baseUrl() {
        return baseUrl;
    }
}
