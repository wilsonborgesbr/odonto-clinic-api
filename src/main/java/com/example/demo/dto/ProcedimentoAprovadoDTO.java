package com.example.demo.dto;

import com.example.demo.enums.NomeProcedimentoEnum;

/** Procedimento aprovado, para a agenda (docs/plano-orcamento-paciente.md, seção 3): sem valor nem número de orçamento. */
public record ProcedimentoAprovadoDTO(String id, NomeProcedimentoEnum nomeProcedimento, String dente, String dentistaId,
                                      String dentistaNome) {}
