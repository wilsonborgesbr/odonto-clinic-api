package com.example.demo.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ComissaoApuracaoTest {

    @Test
    void centavos_NuloOuNaoFinitoValeZero() {
        assertEquals(0, ComissaoApuracao.centavos(null));
        assertEquals(0, ComissaoApuracao.centavos(Double.NaN));
        assertEquals(0, ComissaoApuracao.centavos(Double.POSITIVE_INFINITY));
        assertEquals(0, ComissaoApuracao.centavos(Double.NEGATIVE_INFINITY));
    }

    @Test
    void centavos_ArredondaComoORegraDoCaixa() {
        assertEquals(1234, ComissaoApuracao.centavos(12.34));
        assertEquals(10001, ComissaoApuracao.centavos(100.01));
        assertEquals(-50, ComissaoApuracao.centavos(-0.5));
    }

    @Test
    void comissao_InfinitoNaBaseNaoVazaParaOFechamento() {
        assertEquals(0, ComissaoApuracao.comissao(ComissaoApuracao.centavos(Double.POSITIVE_INFINITY), 40.0));
    }
}
