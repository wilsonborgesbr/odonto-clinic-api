package com.example.demo.asaasfinanceiro;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Textos que vão para a nota fiscal (e daí para o Asaas, a prefeitura e o paciente) não podem revelar dado de saúde
 * (LGPD, art. 11): nada de procedimento, dente, face ou diagnóstico. Também não podem levar número de documento.
 */
public final class TextoFiscal {

    public static final String DESCRICAO_PADRAO = "Prestação de serviços odontológicos";

    /** Termos clínicos sem acento e em minúsculas, comparados como palavras inteiras (ou prefixos marcados com *). */
    private static final Pattern CLINICO = Pattern.compile("\\b("
            + "dentes?|elementos? dentar(io|ios)|faces?|oclusa[li]s?|mesia[li]s?|dista[li]s?|vestibula(r|res)|lingua(l|is)|palatin[ao]s?|incisa[li]s?"
            + "|restaurac(ao|oes)|resinas?|amalgamas?|extrac(ao|oes)|exodontias?|endodont\\w*|canal|canais|implantes?|protes(e|es)"
            + "|coroas?|facetas?|clareamentos?|profilax\\w*|raspage(m|ns)|ortodont\\w*|aparelhos?|periodont\\w*|caries?"
            + "|gengiv\\w*|sisos?|diagnostic\\w*|cid|pulpotomias?|pulpectomias?|cirurgi\\w*|enxertos?|biopsias?|abscess\\w*"
            + "|fraturas?|lesa(o|oes)|prontuarios?|anamneses?|odontogramas?|radiografias?|tomografias?"
            + ")\\b");

    /** Número com 11 dígitos ou mais (CPF, CNPJ, telefone), formatado ou não. */
    private static final Pattern DOCUMENTO = Pattern.compile("\\d(?:[.\\-/ ]?\\d){10,}");

    private TextoFiscal() {}

    public static boolean temDadoClinico(String texto) {
        return texto != null && CLINICO.matcher(normalizar(texto)).find();
    }

    public static boolean temDocumento(String texto) {
        return texto != null && DOCUMENTO.matcher(texto).find();
    }

    private static String normalizar(String texto) {
        return Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
