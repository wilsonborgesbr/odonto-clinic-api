package com.example.demo.service;

import com.example.demo.dto.OrcamentoDTOs;
import com.example.demo.enums.AcaoOrcamentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.model.AprovacaoOrcamento;
import com.example.demo.model.Orcamento;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FusoBrasil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Como o orçamento aparece na API: situação calculada e o que se pode fazer agora. */
final class OrcamentoApresentacao {

    private OrcamentoApresentacao() {}

    static boolean vencido(Orcamento o) {
        return o.getStatus() == StatusOrcamentoEnum.ENVIADO && o.getValidade().isBefore(FusoBrasil.hoje());
    }

    private static String situacao(Orcamento o) {
        return vencido(o) ? "VENCIDO" : o.getStatus().name();
    }

    static OrcamentoDTOs.Resumo resumo(Orcamento o) {
        return new OrcamentoDTOs.Resumo(o.getId(), o.getNumero(), o.getVersao(), o.getStatus(), situacao(o),
                o.getItens().size(), o.getTotalCentavos(), o.getTotalConvenioCentavos(), o.getValidade(),
                o.getCreatedAt(), o.getEnviadoEm(), o.getSucessorId());
    }

    static boolean exibeDocumento(Orcamento o) {
        return !Boolean.FALSE.equals(o.getExibirDocumentoClinica());
    }

    static OrcamentoDTOs.Detalhe detalhe(Orcamento o, boolean pacienteAtivo) {
        return new OrcamentoDTOs.Detalhe(o.getId(), o.getPacienteId(), o.getNumero(), o.getVersao(), o.getRevisao(),
                o.getStatus(), situacao(o), o.getItens(),
                o.getDescontoTipo() == null ? null : new OrcamentoDTOs.Desconto(o.getDescontoTipo(), o.getDescontoValor()),
                o.getDescontoPor(), o.getSubtotalCentavos(), o.getDescontoCentavos(), o.getTotalCentavos(),
                o.getTotalConvenioCentavos(), o.getPagamento(), pagamentoAprovado(o), vencimentos(o), o.getValidade(), o.getPrevisaoInicio(), o.getPrevisaoTermino(),
                o.getObservacoes(), exibeDocumento(o), o.getRetrato(), o.getEnviadoEm(), o.getOrigemId(), o.getSucessorId(), o.getResposta(),
                o.getHistorico(), acoes(o, pacienteAtivo), o.getCreatedAt(), o.getUpdatedAt());
    }

    private static List<AcaoOrcamentoEnum> acoes(Orcamento o, boolean pacienteAtivo) {
        List<AcaoOrcamentoEnum> acoes = new ArrayList<>();
        // Concluir e desfazer não dependem de o paciente estar ativo
        switch (o.getStatus()) {
            case APROVANDO -> acoes.add(AcaoOrcamentoEnum.CONCLUIR_APROVACAO);
            case APROVADO, APROVADO_PARCIAL -> {
                // Com itens já enviados em outro orçamento, desfazer é recusado
                if (podeCorrigir() && o.getSucessorId() == null) {
                    acoes.add(AcaoOrcamentoEnum.DESFAZER);
                }
            }
            case DESFAZENDO -> {
                if (podeCorrigir()) {
                    acoes.add(AcaoOrcamentoEnum.CONCLUIR_CORRECAO);
                }
            }
            default -> {
            }
        }
        // Paciente inativo: o resto é só leitura
        if (!pacienteAtivo) {
            return acoes;
        }
        switch (o.getStatus()) {
            case RASCUNHO -> acoes.addAll(List.of(AcaoOrcamentoEnum.EDITAR, AcaoOrcamentoEnum.EXCLUIR, AcaoOrcamentoEnum.ENVIAR));
            case ENVIADO -> {
                if (o.getSucessorId() == null) {
                    if (!vencido(o)) {
                        acoes.add(AcaoOrcamentoEnum.ENVIAR_WHATSAPP);
                        acoes.add(AcaoOrcamentoEnum.NOVA_VERSAO);
                    }
                    acoes.add(AcaoOrcamentoEnum.APROVAR);
                    acoes.add(AcaoOrcamentoEnum.RECUSAR);
                }
                acoes.add(AcaoOrcamentoEnum.DUPLICAR);
            }
            case RECUSADO -> {
                if (o.getSucessorId() == null) {
                    acoes.add(AcaoOrcamentoEnum.REABRIR);
                }
                acoes.add(AcaoOrcamentoEnum.DUPLICAR);
            }
            case APROVADO, APROVADO_PARCIAL, SUBSTITUIDO -> acoes.add(AcaoOrcamentoEnum.DUPLICAR);
            case APROVANDO, DESFAZENDO -> {
            }
        }
        return acoes;
    }

    private static boolean podeCorrigir() {
        return AuthContextHelper.currentUser().permissoesEfetivas()
                .containsAll(List.of(PermissaoEnum.PROCEDIMENTOS, PermissaoEnum.AUDITORIA_FINANCEIRA));
    }

    private static boolean aprovado(Orcamento o) {
        return o.getAprovacao() != null && o.getStatus() != StatusOrcamentoEnum.APROVANDO;
    }

    private static Orcamento.Pagamento pagamentoAprovado(Orcamento o) {
        return aprovado(o) ? o.getAprovacao().getPagamento() : null;
    }

    /** O retrato da aprovação: mudanças posteriores nas contas aparecem só no financeiro. */
    private static List<OrcamentoDTOs.Vencimento> vencimentos(Orcamento o) {
        if (!aprovado(o)) {
            return null;
        }
        Map<Integer, List<AprovacaoOrcamento.Conta>> porParcela = o.getAprovacao().getContas().stream()
                .collect(Collectors.groupingBy(c -> c.getPlanejada().getParcelaOrcamento(), TreeMap::new, Collectors.toList()));
        return porParcela.values().stream().map(contas -> {
            var primeira = contas.get(0).getPlanejada();
            return new OrcamentoDTOs.Vencimento(primeira.getParcelaOrcamento(), primeira.getParcelasOrcamento(),
                    primeira.getDataVencimento(), primeira.getFormaPagamento(),
                    contas.stream().mapToLong(c -> centavos(c)).sum(),
                    contas.stream().map(c -> new OrcamentoDTOs.Divisao(c.getItemId(), centavos(c))).toList());
        }).toList();
    }

    private static long centavos(AprovacaoOrcamento.Conta c) {
        return Math.round(c.getPlanejada().getValorTotal() * 100);
    }
}
