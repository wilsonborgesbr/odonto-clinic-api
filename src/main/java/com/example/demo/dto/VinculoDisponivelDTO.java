package com.example.demo.dto;

/** Cadastro ativo sem usuário, para o seletor da tela de usuários. {@code tipo}: FUNCIONARIO ou DENTISTA. */
public record VinculoDisponivelDTO(String id, String nome, String tipo) {}
