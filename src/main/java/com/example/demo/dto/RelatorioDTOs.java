package com.example.demo.dto;

import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.CategoriaEstoqueEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Respostas de {@code /api/relatorios} (contrato em docs/contrato-modulo-relatorios.md). Dinheiro e porcentagem com 2
 * casas, variação com 1; {@code null} = sem base ou fora do plano. Nenhuma traz CPF, contato ou dado clínico.
 */
public final class RelatorioDTOs {

    private RelatorioDTOs() {}

    public record Periodo(LocalDate de, LocalDate ate) {}

    // ───────────── produtividade por dentista ─────────────

    public record Agenda(long agendamentos, long realizadas, long faltas, long canceladas, long emAberto,
                         BigDecimal comparecimento, long pacientesAtendidos) {}

    public record VariacaoAgenda(BigDecimal agendamentos, BigDecimal realizadas, BigDecimal faltas, BigDecimal canceladas,
                                 BigDecimal comparecimento, BigDecimal pacientesAtendidos) {}

    public record LinhaDentista(String dentistaId, String nome, boolean ativo, Agenda atual, Agenda anterior, VariacaoAgenda variacao) {}

    public record ProdutividadeDentistas(Periodo periodo, Periodo periodoAnterior, Agenda totais, Agenda anterior,
                                         VariacaoAgenda variacao, List<LinhaDentista> dentistas) {}

    // ───────────── faturamento ─────────────

    public record Receita(BigDecimal receitaBruta, BigDecimal taxas, BigDecimal receitaLiquida, long recebimentos,
                          long pacientesPagantes, BigDecimal ticketMedio) {}

    public record VariacaoReceita(BigDecimal receitaBruta, BigDecimal taxas, BigDecimal receitaLiquida, BigDecimal recebimentos,
                                  BigDecimal pacientesPagantes, BigDecimal ticketMedio) {}

    public record PontoReceita(String chave, LocalDate inicio, LocalDate fim, BigDecimal receitaBruta, BigDecimal taxas,
                               BigDecimal receitaLiquida, long recebimentos) {}

    public record ReceitaPorForma(FormaPagamentoEnum forma, BigDecimal receitaBruta, BigDecimal taxas, BigDecimal receitaLiquida,
                                  long recebimentos, BigDecimal participacao) {}

    public record ReceitaPorOrigem(String origem, BigDecimal receitaBruta, BigDecimal taxas, BigDecimal receitaLiquida,
                                   long recebimentos, BigDecimal participacao) {}

    public record Estornos(long totais, BigDecimal valorTotais, long parciais, BigDecimal valorParciais) {}

    public record Faturamento(String modo, Periodo periodo, Periodo periodoAnterior, String granularidade,
                              FormaPagamentoEnum formaPagamento, String origem, Receita totais, Receita anterior,
                              VariacaoReceita variacao, List<PontoReceita> serie, List<ReceitaPorForma> porForma,
                              List<ReceitaPorOrigem> porOrigem, Estornos estornos) {}

    // ───────────── fluxo de caixa ─────────────

    public record TotaisFluxo(BigDecimal entradas, BigDecimal saidas, BigDecimal resultado, BigDecimal previstoReceber,
                              BigDecimal previstoPagar, BigDecimal resultadoPrevisto) {}

    public record PontoFluxo(String chave, LocalDate inicio, LocalDate fim, BigDecimal entradas, BigDecimal saidas,
                             BigDecimal resultado, BigDecimal saldoAcumulado, BigDecimal previstoReceber,
                             BigDecimal previstoPagar, BigDecimal saldoProjetado) {}

    public record ACreditar(BigDecimal valor, long quantidade) {}

    public record FluxoCaixa(Periodo periodo, String granularidade, boolean incluirPrevisto, TotaisFluxo totais,
                             ACreditar aCreditarNoCartao, List<PontoFluxo> serie) {}

    // ───────────── DRE ─────────────

    public record Despesa(CategoriaContaPagarEnum categoria, BigDecimal valor, BigDecimal percentualReceita) {}

    public record Demonstrativo(BigDecimal receitaBruta, BigDecimal taxasRecebimento, BigDecimal receitaLiquida,
                                List<Despesa> despesas, BigDecimal totalDespesas, BigDecimal resultado, BigDecimal margem) {}

    public record VariacaoDre(BigDecimal receitaBruta, BigDecimal taxasRecebimento, BigDecimal receitaLiquida,
                              BigDecimal totalDespesas, BigDecimal resultado, BigDecimal margem) {}

    public record MesDre(String chave, LocalDate inicio, LocalDate fim, BigDecimal receitaBruta, BigDecimal taxasRecebimento,
                         BigDecimal receitaLiquida, BigDecimal totalDespesas, BigDecimal resultado, BigDecimal margem) {}

    public record Dre(String regime, Periodo periodo, Periodo periodoAnterior, Demonstrativo atual, Demonstrativo anterior,
                      VariacaoDre variacao, List<MesDre> meses) {}

    // ───────────── inadimplência ─────────────

    public record TotaisAtraso(BigDecimal valorEmAtraso, long titulos, long pacientes) {}

    public record TaxaInadimplencia(BigDecimal percentual, BigDecimal valorVencido) {}

    public record FaixaAtraso(String faixa, BigDecimal valor, long titulos) {}

    public record Titulo(String contaId, String pacienteId, String pacienteNome, Integer parcelaAtual, Integer numeroParcelas,
                         LocalDate dataVencimento, long diasAtraso, String faixa, BigDecimal valorTotal, BigDecimal valorPago,
                         BigDecimal saldo) {}

    public record PaginaTitulos(List<Titulo> itens, int pagina, int tamanho, long totalItens, long totalPaginas) {}

    public record Inadimplencia(String modo, LocalDate hoje, LocalDate ate, TotaisAtraso totais, TaxaInadimplencia taxa,
                                List<FaixaAtraso> faixas, String faixa, PaginaTitulos titulos) {}

    // ───────────── Fase 2: procedimentos ─────────────

    public record QuantidadeStatus(StatusProcedimentoEnum status, long quantidade) {}

    public record TotaisProcedimentos(long orcamentos, BigDecimal valorOrcado, long convertidos, BigDecimal valorConvertido,
                                      BigDecimal taxaConversao, long concluidos, BigDecimal valorConcluido, long concluidosSemData,
                                      long aprovadosSemAgenda,
                                      List<QuantidadeStatus> porStatus) {}

    public record LinhaProcedimento(NomeProcedimentoEnum procedimento, long orcamentos, BigDecimal valorOrcado, long convertidos,
                                    BigDecimal valorConvertido, BigDecimal taxaConversao, long concluidos, BigDecimal valorConcluido) {}

    public record Procedimentos(Periodo periodo, TotaisProcedimentos totais, List<LinhaProcedimento> procedimentos) {}

    // ───────────── Fase 2: retenção ─────────────

    public record TotaisRetencao(long pacientesAtendidos, long consultasRealizadas, long pacientesComRetorno, BigDecimal taxaRetorno) {}

    public record PacienteInativo(String pacienteId, String pacienteNome, LocalDate ultimaConsulta, long diasSemConsulta,
                                  long consultasRealizadas) {}

    public record PaginaInativos(List<PacienteInativo> itens, int pagina, int tamanho, long totalItens, long totalPaginas) {}

    public record Retencao(Periodo periodo, LocalDate hoje, int semConsultaHa, LocalDate semConsultaDesde, TotaisRetencao totais,
                           PaginaInativos inativos) {}

    // ───────────── Fase 2: origem de pacientes ─────────────

    /** Campos de dinheiro e {@code pacientesPagantes} {@code null} para quem não tem AUDITORIA_FINANCEIRA. */
    public record CanalOrigem(String canal, long novosPacientes, BigDecimal participacaoNovos, Long pacientesPagantes,
                              BigDecimal receitaLiquida, BigDecimal receitaLiquidaNovos, BigDecimal participacaoReceita) {}

    public record TotaisOrigem(long novosPacientes, Long pacientesPagantes, BigDecimal receitaLiquida, BigDecimal receitaLiquidaNovos) {}

    public record OrigemPacientes(Periodo periodo, boolean receitaVisivel, TotaisOrigem totais, List<CanalOrigem> canais) {}

    // ───────────── Fase 2: estoque ─────────────

    public record TotaisEstoque(long itens, BigDecimal valorImobilizado, long abaixoDoMinimo, long vencidos, long aVencerEm90Dias) {}

    public record CategoriaEstoque(CategoriaEstoqueEnum categoria, long itens, BigDecimal valorImobilizado, BigDecimal participacao) {}

    public record FaixaValidade(String faixa, long itens, BigDecimal valorImobilizado) {}

    public record ItemEstoque(String id, String nomeMaterial, CategoriaEstoqueEnum categoria, Integer quantidadeAtual,
                              Integer quantidadeMinima, String unidadeMedida, LocalDate dataValidade, Long diasParaVencer,
                              BigDecimal valorImobilizado) {}

    public record ListaItensEstoque(List<ItemEstoque> itens, long total) {}

    public record RelatorioEstoque(LocalDate hoje, TotaisEstoque totais, List<CategoriaEstoque> porCategoria,
                                   List<FaixaValidade> validade, ListaItensEstoque abaixoDoMinimo, ListaItensEstoque validadeProxima) {}
}
