package com.example.demo.enums;

/** Situação da conexão da clínica com a própria conta Asaas. */
public enum SyncStatusAsaasEnum {
    ATIVO,
    /** O Asaas recusou a chave (revogada ou expirada): o dono precisa desconectar e conectar de novo. */
    ERRO_AUTH,
    DESCONECTADO
}
