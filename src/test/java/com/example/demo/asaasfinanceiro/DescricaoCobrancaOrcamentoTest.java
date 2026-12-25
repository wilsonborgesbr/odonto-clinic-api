package com.example.demo.asaasfinanceiro;

import com.example.demo.model.ContaReceber;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Na conta de orçamento vale a numeração do orçamento, sem o nome do procedimento. */
class DescricaoCobrancaOrcamentoTest {

    private static String descricao(int parcela, int parcelas) {
        return CobrancaPacienteService.descricao(ContaReceber.builder().descricao("Orçamento 42 · Restauração")
                .parcelaAtual(1).numeroParcelas(2).parcelaOrcamento(parcela).parcelasOrcamento(parcelas).build());
    }

    @Test
    void usaAParcelaDoOrcamento() {
        assertEquals("Atendimento odontológico, entrada", descricao(0, 4));
        assertEquals("Atendimento odontológico, parcela 2 de 4", descricao(2, 4));
        assertEquals("Atendimento odontológico", descricao(1, 1));
    }
}
