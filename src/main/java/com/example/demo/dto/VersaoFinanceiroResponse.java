package com.example.demo.dto;

import java.time.LocalDateTime;

/** Para o polling da tela financeira: mudou o número, recarregar as listas. */
public record VersaoFinanceiroResponse(long versao, LocalDateTime atualizadoEm) {}
