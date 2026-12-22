package com.example.demo.dto;

import com.example.demo.enums.NomeProcedimentoEnum;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Tabela de preços por convênio (docs/contrato-tabela-convenio.md). Enums e datas chegam como texto, para o erro dizer o campo. */
public final class ConvenioDTOs {

    private ConvenioDTOs() {}

    public record ItemTabela(String nomeProcedimento, BigDecimal valorCentavos, String codigoTuss) {}

    public record AlterarTabela(String tabelaVigenteDesde, List<ItemTabela> itens) {}

    /** {@code tabelaVigenteDesde} opcional: informado, muda a vigência do destino. */
    public record CopiarTabela(String convenioOrigemId, String modo, String tabelaVigenteDesde) {}

    /** Reajuste percentual em lote (seção 9.1); {@code simular} devolve sem gravar. */
    public record Reajuste(BigDecimal percentual, String especialidade, String tabelaVigenteDesde, Boolean simular) {}

    public record ReajusteConvenio(int itensAlterados, com.example.demo.model.Convenio convenio) {}

    public record ReajusteParticular(int itensAlterados, TabelaParticular tabela) {}

    public record ResumoVersao(String id, LocalDate vigenteDesde, LocalDate vigenteAte, int quantidadeItens, String alteradaPor,
                               java.time.LocalDateTime alteradaEm) {}

    public record DetalheVersao(String id, LocalDate vigenteDesde, LocalDate vigenteAte, int quantidadeItens, String alteradaPor,
                                java.time.LocalDateTime alteradaEm, List<com.example.demo.model.ItemTabelaConvenio> itens) {}

    /** Fatia 2: resumo "A receber por convênio" e baixa em lote (contrato, seção 7). Valores em reais. */
    public record ResumoConvenio(String convenioId, String convenioNome, Boolean ativo, BigDecimal emAberto, BigDecimal vencido,
                                 long contasEmAberto, BigDecimal recebidoNoPeriodo, BigDecimal glosadoNoPeriodo) {}

    public record TotaisResumo(BigDecimal emAberto, BigDecimal vencido, long contasEmAberto, BigDecimal recebidoNoPeriodo,
                               BigDecimal glosadoNoPeriodo) {}

    public record ResumoAReceber(LocalDate de, LocalDate ate, List<ResumoConvenio> convenios, TotaisResumo totais) {}

    public record ItemLote(String contaReceberId, BigDecimal valor, Boolean glosarDiferenca) {}

    public record BaixaLote(String data, String formaPagamento, BigDecimal valorTotal, List<ItemLote> itens) {}

    public record LoteBaixado(String loteId, String convenioId, LocalDate data, com.example.demo.enums.FormaPagamentoEnum formaPagamento,
                              BigDecimal valorTotal, BigDecimal valorGlosado, List<com.example.demo.model.ContaReceber> contas) {}

    /** {@code origem}: CONVENIO (tabela do convênio) ou PARTICULAR (tabela da clínica); nula sem valor sugerido. */
    public record ValorSugerido(String convenioId, String convenioNome, NomeProcedimentoEnum nomeProcedimento, Long valorCentavos,
                                String codigoTuss, LocalDate tabelaVigenteDesde, String origem) {}

    public record TabelaParticular(LocalDate tabelaVigenteDesde, List<com.example.demo.model.ItemTabelaConvenio> itens,
                                   String tabelaAlteradaPor, java.time.LocalDateTime tabelaAlteradaEm) {}
}
