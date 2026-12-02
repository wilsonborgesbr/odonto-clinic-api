package com.example.demo.asaas;

/** Falha numa chamada ao Asaas. A mensagem traz só o status e os códigos de erro: nunca a chave nem dados do cliente. */
public class AsaasApiException extends RuntimeException {

    private final int status;

    public AsaasApiException(int status, String codigos) {
        super("Asaas API " + status + (codigos == null || codigos.isBlank() ? "" : " (" + codigos + ")"));
        this.status = status;
    }

    public AsaasApiException(String mensagem, Throwable causa) {
        super(mensagem, causa);
        this.status = 0;
    }

    public int status() { return status; }

    public boolean naoEncontrado() { return status == 404; }

    /** Dados recusados pelo Asaas (CPF/CNPJ, e-mail...): o dono pode corrigir. */
    public boolean dadosRecusados() { return status == 400; }
}
