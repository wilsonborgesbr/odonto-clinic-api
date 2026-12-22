package com.example.demo.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code nomeConvidante} só vem no convite, e quando quem convidou ainda existe. {@code contaExistente} só vem no convite:
 * true quando o e-mail já tem conta com senha (aceitar pede a senha atual), false quando a senha será criada.
 */
public record ValidarTokenResponseDTO(boolean valido, String nomeUsuario, String clinicaNome, String clinicaCodigo,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) String nomeConvidante,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Boolean contaExistente) {

    public ValidarTokenResponseDTO(boolean valido, String nomeUsuario, String clinicaNome, String clinicaCodigo) {
        this(valido, nomeUsuario, clinicaNome, clinicaCodigo, null, null);
    }

    public ValidarTokenResponseDTO(boolean valido, String nomeUsuario, String clinicaNome, String clinicaCodigo, String nomeConvidante) {
        this(valido, nomeUsuario, clinicaNome, clinicaCodigo, nomeConvidante, null);
    }
}
