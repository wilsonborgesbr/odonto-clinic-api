package com.example.demo.util;

import com.example.demo.exception.CampoInvalidoException;

import java.nio.charset.StandardCharsets;

/** O BCrypt recusa senha com mais de 72 bytes; acentos ocupam 2. Conferir antes de gravar ou de queimar um token. */
public final class LimiteSenha {

    public static final int MAX_BYTES = 72;
    public static final String MENSAGEM =
            "Senha muito longa. Use até 72 caracteres (acentos e símbolos ocupam mais espaço).";

    private LimiteSenha() {}

    public static void exigir(String campo, String senha) {
        if (senha != null && senha.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new CampoInvalidoException(campo, MENSAGEM);
        }
    }
}
