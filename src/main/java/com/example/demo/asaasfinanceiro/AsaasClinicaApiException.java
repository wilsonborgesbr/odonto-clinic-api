package com.example.demo.asaasfinanceiro;

import java.util.List;

/**
 * Falha numa chamada à conta Asaas de uma clínica. A mensagem traz só o status e os códigos de erro do Asaas:
 * nunca a chave, o token do webhook nem dados da conta.
 */
public class AsaasClinicaApiException extends RuntimeException {

    private final int status;
    private final List<String> descricoes;
    private final List<String> codigos;

    public AsaasClinicaApiException(int status, String codigos) {
        this(status, codigos, List.of());
    }

    /** As descrições vão só para a resposta ao usuário da clínica (podem citar dados do pagador): nunca para o log. */
    public AsaasClinicaApiException(int status, String codigos, List<String> descricoes) {
        super("Asaas (conta da clínica) " + status + (codigos == null || codigos.isBlank() ? "" : " (" + codigos + ")"));
        this.status = status;
        this.descricoes = List.copyOf(descricoes);
        this.codigos = codigos == null || codigos.isBlank() ? List.of()
                : java.util.Arrays.stream(codigos.split(",")).map(String::trim).filter(c -> !c.isEmpty()).toList();
    }

    public AsaasClinicaApiException(String mensagem, Throwable causa) {
        super(mensagem, causa);
        this.status = 0;
        this.descricoes = List.of();
        this.codigos = List.of();
    }

    /** Textos de erro do Asaas, em português, para mostrar ao usuário. */
    public List<String> descricoes() { return descricoes; }

    /** Códigos de erro do Asaas (campo {@code code} de {@code errors}), por exemplo {@code invalid_person_type}. */
    public boolean temCodigo(String codigo) { return codigos.contains(codigo); }

    /** 0 = sem resposta do Asaas (rede, tempo esgotado ou resposta ilegível). */
    public int status() { return status; }

    public boolean naoEncontrado() { return status == 404; }

    /** Chave revogada, expirada ou de outro ambiente. */
    public boolean chaveRecusada() { return status == 401 || status == 403; }

    /** Vale tentar de novo depois: sem comunicação, limite de requisições ou erro do lado do Asaas. */
    public boolean indisponivel() { return status == 0 || status == 429 || status >= 500; }
}
