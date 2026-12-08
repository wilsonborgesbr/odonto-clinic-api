package com.example.demo.asaasfinanceiro;

/** Conferência local do CPF antes de mandar ao Asaas (dígitos verificadores). */
final class Cpf {

    private Cpf() {
    }

    /** Só os dígitos, ou null se não sobrar nenhum. */
    static String digitos(String valor) {
        if (valor == null) {
            return null;
        }
        String d = valor.replaceAll("[^0-9]", "");
        return d.isEmpty() ? null : d;
    }

    static boolean valido(String digitos) {
        if (digitos == null || !digitos.matches("[0-9]{11}") || digitos.chars().distinct().count() == 1) {
            return false;
        }
        return digito(digitos, 9) == digitos.charAt(9) - '0' && digito(digitos, 10) == digitos.charAt(10) - '0';
    }

    private static int digito(String d, int posicao) {
        int soma = 0;
        for (int i = 0; i < posicao; i++) {
            soma += (d.charAt(i) - '0') * (posicao + 1 - i);
        }
        int resto = (soma * 10) % 11;
        return resto == 10 ? 0 : resto;
    }
}
