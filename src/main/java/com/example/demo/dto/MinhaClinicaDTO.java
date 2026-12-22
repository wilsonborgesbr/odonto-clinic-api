package com.example.demo.dto;

import java.time.LocalDateTime;

/** Clínica da conta em {@code GET /auth/minhas-clinicas} (docs/contrato-conta-unica.md). */
public record MinhaClinicaDTO(String id, String codigo, String nome, LocalDateTime logotipoAtualizadoEm, boolean atual) {}
