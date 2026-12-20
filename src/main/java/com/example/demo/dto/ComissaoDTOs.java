package com.example.demo.dto;

import com.example.demo.dto.RelatorioDTOs.Periodo;
import com.example.demo.enums.BaseComissaoEnum;
import com.example.demo.enums.EspecialidadeEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.TipoCalculoRegraEnum;
import com.example.demo.enums.ModeloRemuneracaoEnum;
import com.example.demo.enums.MotivoAjusteComissaoEnum;
import com.example.demo.enums.OrigemDiariaEnum;
import com.example.demo.enums.SituacaoDiariaEnum;
import com.example.demo.enums.TipoDiariaEnum;
import com.example.demo.enums.StatusFechamentoComissaoEnum;
import com.example.demo.enums.TipoItemComissaoEnum;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Comissões de dentistas e faturamento por dentista (docs/contrato-modulo-relatorios.md, seções 14 a 22). Dinheiro e
 * percentual com 2 casas. Sem CPF, contato, descrição da conta ou dado clínico.
 */
public final class ComissaoDTOs {

    private ComissaoDTOs() {}

    // ───────────── apuração ─────────────

    public record ComissaoDentista(String dentistaId, String nome, Boolean ativo, BigDecimal percentualPadrao, BigDecimal valorBase,
                                   BigDecimal comissaoGerada, BigDecimal jaFechada, BigDecimal aFechar, long itensAFechar,
                                   long semPercentual, BigDecimal ajustesPendentes, BigDecimal totalAFechar,
                                   ModeloRemuneracaoEnum modeloRemuneracao, BigDecimal valorDiaria, BigDecimal diarias,
                                   BigDecimal diariasJaFechadas, BigDecimal diariasAFechar, long quantidadeDiariasAFechar,
                                   Long valorFixoPadraoCentavos) {}

    public record SemDentista(BigDecimal valorBase, long itens) {}

    public record TotaisComissao(BigDecimal valorBase, BigDecimal comissaoGerada, BigDecimal jaFechada, BigDecimal aFechar,
                                 BigDecimal ajustesPendentes, BigDecimal totalAFechar, BigDecimal diarias,
                                 BigDecimal diariasJaFechadas, BigDecimal diariasAFechar) {}

    public record ItemComissao(String chave, TipoItemComissaoEnum tipo, String contaReceberId, String recebimentoId,
                               String procedimentoId, String pacienteId, String pacienteNome, LocalDate data, BigDecimal valorBase,
                               BigDecimal percentual, BigDecimal valorComissao, BaseComissaoEnum baseCalculo, boolean disputaGanha,
                               String diariaId, TipoDiariaEnum tipoDiaria, OrigemPercentualEnum origemPercentual,
                               TipoCalculoRegraEnum tipoCalculo, Long valorFixoCentavos) {}

    public record AjusteComissao(String chave, String itemChave, String fechamentoOrigemId, MotivoAjusteComissaoEnum motivo,
                                 String contaReceberId, String recebimentoId, String procedimentoId, String pacienteId,
                                 String pacienteNome, BigDecimal valorBaseAnterior, BigDecimal valorBaseAtual, BigDecimal percentual,
                                 BigDecimal valor, LocalDateTime criadoEm, String diariaId, Long valorFixoCentavos) {}

    public record Comissoes(Periodo periodo, BaseComissaoEnum base, List<ComissaoDentista> dentistas, SemDentista semDentista,
                            TotaisComissao totais, List<ItemComissao> itens, List<AjusteComissao> ajustes) {}

    // ───────────── fechamentos ─────────────

    public record NovoFechamento(String dentistaId, String de, String ate) {}

    public record PagarFechamento(String dataPagamento, Boolean gerarContaPagar) {}

    public record Fechamento(String id, String dentistaId, String dentistaNome, LocalDate periodoInicio, LocalDate periodoFim,
                             BaseComissaoEnum base, BigDecimal valorBase, BigDecimal valorComissaoBruta, BigDecimal valorAjustes,
                             BigDecimal valorFinal, int quantidadeItens, int quantidadeAjustes, StatusFechamentoComissaoEnum status,
                             LocalDateTime fechadoEm, String fechadoPorNome, LocalDateTime pagoEm, String pagoPorNome,
                             LocalDate dataPagamento, String contaPagarId, LocalDateTime canceladoEm, String canceladoPorNome,
                             Long versao, List<ItemComissao> itens, List<AjusteComissao> ajustes, BigDecimal valorDiarias,
                             int quantidadeDiarias) {}

    public record PaginaFechamentos(List<Fechamento> itens, int pagina, int tamanho, long total) {}

    // ───────────── configuração ─────────────

    public record PercentualDentista(String dentistaId, String nome, Boolean ativo, BigDecimal percentualComissaoPadrao,
                                     ModeloRemuneracaoEnum modeloRemuneracao, BigDecimal valorDiaria, List<Regra> regras,
                                     Long valorFixoPadraoCentavos) {}

    /** Regra de comissão: no pedido os enums chegam como texto, para o erro dizer o campo. */
    public record Regra(String escopo, String especialidade, String nomeProcedimento, String tipoCalculo, BigDecimal percentual,
                        BigDecimal valorFixoCentavos) {}

    public record RegrasDentista(String dentistaId, String nome, ModeloRemuneracaoEnum modeloRemuneracao,
                                 BigDecimal percentualComissaoPadrao, List<Regra> regras, Long valorFixoPadraoCentavos) {}

    public record AlterarRegras(List<Regra> regras) {}

    public record ProcedimentoDoCatalogo(NomeProcedimentoEnum nomeProcedimento, String nome, EspecialidadeEnum especialidade) {}

    public record CatalogoProcedimentos(List<ProcedimentoDoCatalogo> procedimentos, List<EspecialidadeEnum> especialidades) {}

    public record AlterarRemuneracao(String modeloRemuneracao, BigDecimal percentualComissaoPadrao, BigDecimal valorDiaria,
                                     BigDecimal valorFixoPadraoCentavos) {}

    public record ConfiguracaoComissao(BaseComissaoEnum baseComissao, boolean podeEditar, List<PercentualDentista> dentistas) {}

    public record AlterarBase(String baseComissao) {}

    public record AlterarPercentualDentista(BigDecimal percentualComissaoPadrao) {}

    public record ComissaoProcedimento(String procedimentoId, String dentistaId, String dentistaNome,
                                       BigDecimal percentualComissaoAplicado, BigDecimal percentualPadraoDoDentista,
                                       ModeloRemuneracaoEnum modeloRemuneracao, EspecialidadeEnum especialidade,
                                       OrigemPercentualEnum origemPercentual, BigDecimal percentualPelaRegra,
                                       TipoCalculoRegraEnum tipoCalculo, Long valorFixoComissaoCentavos,
                                       Long valorFixoPadraoDoDentistaCentavos, Long valorFixoPelaRegraCentavos,
                                       boolean valorFixoAcimaDoValor) {}

    public record AlterarPercentualProcedimento(BigDecimal percentualComissaoAplicado, BigDecimal valorFixoComissaoCentavos) {}

    // ───────────── faturamento por dentista ─────────────

    public record FaturamentoDentista(String dentistaId, String nome, Boolean ativo, BigDecimal receitaBruta, BigDecimal taxas,
                                      BigDecimal receitaLiquida, BigDecimal participacao, long recebimentos, long pacientesPagantes,
                                      BigDecimal ticketMedio, long procedimentosConcluidos, BigDecimal valorProduzido,
                                      BigDecimal comissao, BigDecimal margemAposComissao, BigDecimal diarias,
                                      BigDecimal remuneracaoTotal) {}

    public record FaturamentoSemDentista(BigDecimal receitaBruta, BigDecimal taxas, BigDecimal receitaLiquida, BigDecimal participacao,
                                         long recebimentos, long pacientesPagantes, BigDecimal ticketMedio,
                                         long procedimentosConcluidos, BigDecimal valorProduzido) {}

    public record TotaisFaturamentoDentistas(BigDecimal receitaBruta, BigDecimal taxas, BigDecimal receitaLiquida, long recebimentos,
                                             long pacientesPagantes, BigDecimal ticketMedio, long procedimentosConcluidos,
                                             BigDecimal valorProduzido, BigDecimal comissao, BigDecimal margemAposComissao,
                                             BigDecimal diarias, BigDecimal remuneracaoTotal) {}

    public record FaturamentoPorDentista(Periodo periodo, BaseComissaoEnum base, List<FaturamentoDentista> dentistas,
                                         FaturamentoSemDentista semDentista, TotaisFaturamentoDentistas totais) {}

    // ───────────── diárias de atendimento ─────────────

    public record Diaria(String id, String dentistaId, String dentistaNome, LocalDate data, TipoDiariaEnum tipo, BigDecimal valor,
                         boolean valorPadrao, OrigemDiariaEnum origem, String observacao, SituacaoDiariaEnum situacao,
                         String fechamentoId, String criadoPorNome, LocalDateTime criadoEm) {}

    public record Diarias(Periodo periodo, List<Diaria> diarias, long quantidade, BigDecimal total) {}

    public record SugestaoDiaria(String dentistaId, String dentistaNome, LocalDate data, long atendimentos, BigDecimal valor) {}

    public record SugestoesDiaria(Periodo periodo, List<SugestaoDiaria> sugestoes) {}

    public record NovaDiaria(String dentistaId, String data, String tipo, BigDecimal valor, String observacao) {}

    public record LoteDiarias(String dentistaId, List<String> datas, String tipo, String origem, String observacao) {}

    public record ResultadoLote(List<Diaria> criadas, List<LocalDate> ignoradas) {}

    public record AlterarDiaria(String tipo, BigDecimal valor, String observacao) {}
}
