package com.example.demo.asaasfinanceiro;

/**
 * Falha numa chamada à conta Asaas de uma clínica. A mensagem traz só o status e os códigos de erro do Asaas:
 * nunca a chave, o token do webhook nem dados da conta.
 */
public class AsaasClinicaApiException extends RuntimeException {

    private final int status;

    public AsaasClinicaApiException(int status, String codigos) {
        super("Asaas (conta da clínica) " + status + (codigos == null || codigos.isBlank() ? "" : " (" + codigos + ")"));
        this.status = status;
    }

    public AsaasClinicaApiException(String mensagem, Throwable causa) {
        super(mensagem, causa);
        this.status = 0;
    }

    /** 0 = sem resposta do Asaas (rede, tempo esgotado ou resposta ilegível). */
    public int status() { return status; }

    public boolean naoEncontrado() { return status == 404; }

    /** Chave revogada, expirada ou de outro ambiente. */
    public boolean chaveRecusada() { return status == 401 || status == 403; }

    /** Vale tentar de novo depois: sem comunicação, limite de requisições ou erro do lado do Asaas. */
    public boolean indisponivel() { return status == 0 || status == 429 || status >= 500; }
}
