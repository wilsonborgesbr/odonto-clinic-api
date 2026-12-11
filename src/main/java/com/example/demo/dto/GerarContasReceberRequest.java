package com.example.demo.dto;

import java.time.LocalDate;

/** Opcional: sem a data, vale a "data do primeiro pagamento" do procedimento. */
public record GerarContasReceberRequest(LocalDate dataPrimeiroVencimento) {}
