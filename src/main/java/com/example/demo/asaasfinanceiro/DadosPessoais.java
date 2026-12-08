package com.example.demo.asaasfinanceiro;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Textos que o Asaas devolve podem citar o CPF/CNPJ do pagador (ex.: "O CPF 529.982.247-25 está bloqueado."). Eles vão
 * para a tela de quem tem só a permissão do financeiro, que não necessariamente pode ver o cadastro do paciente: todo
 * número com 11 dígitos ou mais (CPF, CNPJ, telefone), formatado ou não, sai como "***".
 */
final class DadosPessoais {

    /** Sequência de dígitos que pode ter ponto, hífen, barra ou espaço entre eles. */
    private static final Pattern NUMERO = Pattern.compile("\\d(?:[.\\-/ ]?\\d)+");
    static final String MASCARA = "***";

    private DadosPessoais() {
    }

    static String semDocumentos(String texto) {
        if (texto == null) {
            return null;
        }
        Matcher m = NUMERO.matcher(texto);
        StringBuilder saida = new StringBuilder();
        while (m.find()) {
            long digitos = m.group().chars().filter(Character::isDigit).count();
            m.appendReplacement(saida, digitos >= 11 ? MASCARA : Matcher.quoteReplacement(m.group()));
        }
        m.appendTail(saida);
        return saida.toString();
    }
}
