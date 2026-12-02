package com.example.demo.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 403 por limite de capacidade ou módulo que o plano contratado não inclui. A resposta leva {@code codigo} estável. */
public class ForaDoPlanoException extends ResponseStatusException {

    public static final String CODIGO = "FORA_DO_PLANO";

    public ForaDoPlanoException(String mensagem) {
        super(HttpStatus.FORBIDDEN, mensagem);
    }
}
