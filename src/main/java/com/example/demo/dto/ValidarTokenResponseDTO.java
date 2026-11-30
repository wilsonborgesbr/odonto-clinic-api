package com.example.demo.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** {@code nomeConvidante} só vem no convite, e quando quem convidou ainda existe. */
public record ValidarTokenResponseDTO(boolean valido, String nomeUsuario, String clinicaNome, String clinicaCodigo,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) String nomeConvidante) {

    public ValidarTokenResponseDTO(boolean valido, String nomeUsuario, String clinicaNome, String clinicaCodigo) {
        this(valido, nomeUsuario, clinicaNome, clinicaCodigo, null);
    }
}
