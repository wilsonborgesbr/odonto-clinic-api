package com.example.demo.util;

import com.example.demo.dto.RegisterClinicaRequestDTO;

import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Código da clínica gerado a partir do nome, quando o cadastro não informa um (docs/contrato-conta-unica.md, seção 6).
 * Segue as mesmas regras do código digitado: 4 a 40 caracteres, minúsculas sem acento, números e hífens.
 */
public final class CodigoClinica {

    public static final int MAX = 40;
    static final int MIN = 4;
    static final int TAMANHO_SUFIXO = 4;
    static final String PADRAO_SEM_NOME = "clinica";
    private static final Pattern REGEX = Pattern.compile(RegisterClinicaRequestDTO.REGEX_CODIGO);
    private static final String ALFABETO = "abcdefghijkmnpqrstuvwxyz23456789";
    private static final SecureRandom ALEATORIO = new SecureRandom();

    private CodigoClinica() {
    }

    /** "Clínica Sorriso & Cia." vira "clinica-sorriso-cia". Nome sem letras nem números vira "clinica". */
    public static String base(String nome) {
        String semAcento = Normalizer.normalize(nome == null ? "" : nome, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String codigo = semAcento.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (codigo.length() > MAX) {
            codigo = codigo.substring(0, MAX).replaceAll("-+$", "");
        }
        if (codigo.isEmpty()) {
            return PADRAO_SEM_NOME;
        }
        // Nome curto (ex.: "Oi") ganha sufixo para chegar ao mínimo
        return codigo.length() < MIN ? comSufixo(codigo) : codigo;
    }

    /** Variação para quando o código já existe: a base cortada para caber, mais um sufixo curto aleatório. */
    public static String comSufixo(String base) {
        int espaco = MAX - TAMANHO_SUFIXO - 1;
        String inicio = base.length() > espaco ? base.substring(0, espaco).replaceAll("-+$", "") : base;
        StringBuilder sufixo = new StringBuilder(TAMANHO_SUFIXO);
        for (int i = 0; i < TAMANHO_SUFIXO; i++) {
            sufixo.append(ALFABETO.charAt(ALEATORIO.nextInt(ALFABETO.length())));
        }
        return inicio + "-" + sufixo;
    }

    public static boolean valido(String codigo) {
        return codigo != null && REGEX.matcher(codigo).matches();
    }
}
