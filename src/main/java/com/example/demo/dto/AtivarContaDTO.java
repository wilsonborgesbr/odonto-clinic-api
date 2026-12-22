package com.example.demo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AtivarContaDTO {

    @NotBlank(message = "O token é obrigatório")
    private String token;

    /** Para quem ainda não tem conta (ou tem conta bloqueada pela migração): cria a senha. */
    @Size(min = 6, max = 72, message = "A senha deve ter entre 6 e 72 caracteres")
    private String novaSenha;

    /** Para quem já tem conta: a senha atual da conta, que não muda. */
    private String senha;
}
