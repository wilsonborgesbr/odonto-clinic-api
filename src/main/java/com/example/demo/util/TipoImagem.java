package com.example.demo.util;

/** Tipo da imagem pela assinatura do arquivo (não pela extensão nem pelo tipo informado). */
public final class TipoImagem {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP = {'W', 'E', 'B', 'P'};

    private TipoImagem() {}

    /** {@code image/png}, {@code image/jpeg}, {@code image/webp} (se aceito) ou nulo. */
    public static String detectar(byte[] dados, boolean aceitaWebp) {
        if (comeca(dados, PNG, 0)) {
            return "image/png";
        }
        if (comeca(dados, JPEG, 0)) {
            return "image/jpeg";
        }
        if (aceitaWebp && comeca(dados, RIFF, 0) && comeca(dados, WEBP, 8)) {
            return "image/webp";
        }
        return null;
    }

    private static boolean comeca(byte[] dados, byte[] assinatura, int inicio) {
        if (dados.length < inicio + assinatura.length) {
            return false;
        }
        for (int i = 0; i < assinatura.length; i++) {
            if (dados[inicio + i] != assinatura[i]) {
                return false;
            }
        }
        return true;
    }
}
