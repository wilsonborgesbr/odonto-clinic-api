package com.example.demo.dto;

import com.example.demo.enums.FormaPagamentoEnum;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDate;

/** Baixa manual de uma conta a receber. Sem {@code data}, vale hoje (horário de Brasília). */
public record RegistrarRecebimentoRequest(
        @NotNull(message = "Informe o valor recebido.")
        @Positive(message = "Valor recebido deve ser maior que zero.")
        Double valor,
        @NotNull(message = "Informe a forma de pagamento usada.")
        FormaPagamentoEnum formaPagamento,
        LocalDate data) {}
