package com.example.demo.dto;

import com.example.demo.enums.AcaoOrcamentoEnum;
import com.example.demo.enums.FaceDenteEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.MotivoRecusaOrcamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.RegiaoEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.TipoDescontoEnum;
import com.example.demo.model.Orcamento;
import com.example.demo.util.CalculoOrcamento;
import com.example.demo.util.DenteFdi;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Contrato de /api/orcamentos (docs/plano-orcamento-paciente.md, seção 3). */
public final class OrcamentoDTOs {

    private static final String MSG_OBSERVACOES = "A observação aceita até 1.000 caracteres.";

    private OrcamentoDTOs() {}

    public record Rascunho(
            @NotBlank(message = "Paciente é obrigatório.") String pacienteId,
            Long revisao,
            @Size(max = CalculoOrcamento.MAXIMO_DE_ITENS, message = "O orçamento aceita no máximo 50 itens.")
            List<@NotNull(message = "Item inválido.") @Valid Item> itens,
            @Valid Desconto desconto,
            Orcamento.Pagamento pagamento,
            LocalDate validade,
            LocalDate previsaoInicio,
            LocalDate previsaoTermino,
            @Size(max = 1000, message = MSG_OBSERVACOES) String observacoes,
            Boolean exibirDocumentoClinica) {}

    public record Item(
            String id,
            @NotNull(message = "Selecione o procedimento.") NomeProcedimentoEnum nomeProcedimento,
            @Size(max = 500, message = "A descrição aceita até 500 caracteres.") String descricao,
            @Pattern(regexp = DenteFdi.REGEX_OPCIONAL, message = DenteFdi.MENSAGEM) String dente,
            List<@NotNull(message = "Face inválida.") FaceDenteEnum> faces,
            RegiaoEnum regiao,
            String dentistaId,
            String convenioId,
            @NotNull(message = "Informe o valor.")
            @Min(value = 0, message = "O valor deve ficar entre R$ 0,00 e R$ 100.000,00.")
            @Max(value = CalculoOrcamento.VALOR_MAXIMO_DO_ITEM, message = "O valor deve ficar entre R$ 0,00 e R$ 100.000,00.")
            Long valorCentavos,
            String procedimentoOrigemId) {}

    public record Desconto(
            @NotNull(message = "Informe o tipo do desconto.") TipoDescontoEnum tipo,
            @NotNull(message = "Informe o desconto.") @Min(value = 0, message = "O desconto não pode ser negativo.")
            Long valor) {}

    public record Envio(Long revisao) {}

    /** Corpo de aprovar e da prévia; validado no serviço, porque concluir uma aprovação não tem corpo. */
    public record Aprovar(Long revisao, List<String> itensAprovados, LocalDate dataResposta, Orcamento.Pagamento pagamento,
                          Long totalEsperadoCentavos) {}

    public record Previa(long totalCentavos, int quantidadeContas, List<Vencimento> vencimentos) {}

    /** {@code parcela} 0 é a entrada. */
    public record Vencimento(int parcela, int parcelas, LocalDate vencimento, FormaPagamentoEnum formaPagamento,
                             long valorCentavos, List<Divisao> divisao) {}

    public record Divisao(String itemId, long valorCentavos) {}

    /** O orçamento, nos mesmos campos das outras rotas, e o que foi gerado. */
    public record Aprovado(@JsonUnwrapped Detalhe orcamento, ContasGeradas contasGeradas) {}

    public record ContasGeradas(int quantidade, long totalCentavos) {}

    public record Recusa(
            Long revisao,
            @NotNull(message = "Informe a data da resposta.") LocalDate dataResposta,
            MotivoRecusaOrcamentoEnum motivo,
            @Size(max = 500, message = "A anotação aceita até 500 caracteres.") String anotacao) {}

    public record Duplicacao(Boolean somenteNaoAprovados) {}

    public record Configuracao(
            @Min(value = 1, message = "A validade deve ficar entre 1 e 365 dias.")
            @Max(value = 365, message = "A validade deve ficar entre 1 e 365 dias.")
            Integer validadeDias,
            @Size(max = 1000, message = MSG_OBSERVACOES) String observacaoPadrao) {}

    public record Detalhe(
            String id,
            String pacienteId,
            int numero,
            int versao,
            long revisao,
            StatusOrcamentoEnum status,
            /** O status, ou VENCIDO quando o enviado passou da validade. */
            String situacao,
            List<Orcamento.Item> itens,
            Desconto desconto,
            Orcamento.Autor descontoPor,
            long subtotalCentavos,
            long descontoCentavos,
            long totalCentavos,
            long totalConvenioCentavos,
            Orcamento.Pagamento pagamento,
            Orcamento.Pagamento pagamentoAprovado,
            List<Vencimento> vencimentos,
            LocalDate validade,
            LocalDate previsaoInicio,
            LocalDate previsaoTermino,
            String observacoes,
            boolean exibirDocumentoClinica,
            Orcamento.Retrato retrato,
            LocalDateTime enviadoEm,
            String origemId,
            String sucessorId,
            Orcamento.Resposta resposta,
            List<Orcamento.Evento> historico,
            List<AcaoOrcamentoEnum> acoes,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {}

    public record Resumo(
            String id,
            int numero,
            int versao,
            StatusOrcamentoEnum status,
            String situacao,
            int quantidadeItens,
            long totalCentavos,
            long totalConvenioCentavos,
            LocalDate validade,
            LocalDateTime createdAt,
            LocalDateTime enviadoEm,
            String sucessorId) {}

    /** Um "Orçado" que ainda pode entrar em um orçamento. */
    public record ProcedimentoDisponivel(
            String id,
            NomeProcedimentoEnum nomeProcedimento,
            String descricao,
            String dente,
            List<FaceDenteEnum> faces,
            RegiaoEnum regiao,
            String dentistaId,
            String convenioId,
            Long valorCentavos,
            FormaPagamentoEnum formaPagamento) {}
}
