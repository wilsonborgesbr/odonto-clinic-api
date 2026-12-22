package com.example.demo.dto;

import com.example.demo.model.Paciente;

import java.time.LocalDateTime;

public record PacienteResumoDTO(
        String id,
        String nomeCompleto,
        String pacienteCelular,
        LocalDateTime fotoAtualizadaEm
) {
    public PacienteResumoDTO(Paciente paciente) {
        this(paciente.getId(), paciente.getNomeCompleto(), paciente.getTelefoneCelular(),
                paciente.getFotoAtualizadaEm());
    }
}
