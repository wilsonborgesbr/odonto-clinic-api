package com.example.demo.service;

import com.example.demo.dto.OrcamentoDTOs;
import com.example.demo.enums.EventoOrcamentoEnum;
import com.example.demo.enums.FaseAprovacaoEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.Agendamento;
import com.example.demo.model.AprovacaoOrcamento;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasNotaFiscal;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Orcamento;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.CalculoOrcamento;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.FusoGravacao;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Aprovar, retomar e desfazer (docs/plano-orcamento-paciente.md, seções 5.1 a 5.4). Sem transação no banco: o diário vai
 * para o orçamento antes, cada gravação é condicionada ao estado lido e uma queda em qualquer ponto é retomada por ele.
 * Procedimentos e contas entram por {@code insert}, nunca {@code save}: a retomada não sobrescreve uma conta já paga.
 */
@Service
public class OrcamentoAprovacaoService {

    static final String MSG_JA_APROVADO = "Este orçamento já foi aprovado.";
    static final String MSG_EM_ANDAMENTO = "A aprovação está em andamento. Aguarde um minuto.";
    static final String MSG_TOTAL = "O total mudou. Confira os valores e confirme novamente.";
    static final String MSG_ENVIADOS_EM_OUTRO = "Os itens deste orçamento já foram enviados em outro orçamento.";
    static final String MSG_RECEBIMENTO = "Há conta paga ou com recebimento registrado.";
    static final String MSG_NOTA = "Há nota fiscal vinculada a uma das contas.";
    static final String MSG_COBRANCA = "Há cobrança no Asaas para uma das contas. Cancele-a no painel do Asaas antes.";
    static final String MSG_CONSULTA = "Há consulta ligada a um dos procedimentos. Cancele a consulta antes.";
    static final String MSG_SITUACAO_PROCEDIMENTO = "Um dos procedimentos já foi agendado, iniciado, concluído ou cancelado.";
    static final String MSG_CONTA_MANUAL = "Há conta criada à mão para um dos procedimentos.";
    static final String MSG_CONTA_MUDOU = "Uma das contas foi alterada durante a correção.";
    static final Duration TRAVA_EXPIRA = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(OrcamentoAprovacaoService.class);

    private final OrcamentoService orcamentos;
    private final MongoTemplate mongoTemplate;
    private final VersaoFinanceiroService versoes;
    private final ComissaoApuracao comissoes;

    public OrcamentoAprovacaoService(OrcamentoService orcamentos, MongoTemplate mongoTemplate, VersaoFinanceiroService versoes,
                                     ComissaoApuracao comissoes) {
        this.orcamentos = orcamentos;
        this.mongoTemplate = mongoTemplate;
        this.versoes = versoes;
        this.comissoes = comissoes;
    }

    // ───────────── aprovar ─────────────

    public OrcamentoDTOs.Previa previa(String id, OrcamentoDTOs.Aprovar pedido) {
        Orcamento o = orcamentos.daClinica(id);
        Simulacao s = validar(o, pedido, false);
        return new OrcamentoDTOs.Previa(s.total(), s.vencimentos().stream().mapToInt(v -> v.divisao().size()).sum(),
                s.vencimentos().stream().map(v -> new OrcamentoDTOs.Vencimento(v.parcela(), v.parcelas(), v.vencimento(),
                        s.pagamento().getFormaPagamento(), v.valorCentavos(), v.divisao().stream()
                        .map(d -> new OrcamentoDTOs.Divisao(d.itemId(), d.valorCentavos())).toList())).toList());
    }

    public OrcamentoDTOs.Aprovado aprovar(String id, OrcamentoDTOs.Aprovar pedido) {
        Orcamento o = orcamentos.daClinica(id);
        // Com uma aprovação interrompida, o corpo é ignorado: vale o diário
        if (o.getStatus() == StatusOrcamentoEnum.APROVANDO) {
            return executar(o, assumir(o));
        }
        Simulacao s = validar(o, pedido, true);
        AprovacaoOrcamento aprovacao = planejar(o, s);
        Update plano = new Update().set("status", StatusOrcamentoEnum.APROVANDO).set("aprovacao", aprovacao);
        boolean gravou = gravar(o, Criteria.where("status").is(StatusOrcamentoEnum.ENVIADO)
                .and("revisao").is(o.getRevisao()).and("sucessorId").is(null), plano);
        if (!gravou) {
            Orcamento atual = orcamentos.daClinica(id);
            throw conflito(switch (atual.getStatus()) {
                case APROVANDO -> MSG_EM_ANDAMENTO;
                case APROVADO, APROVADO_PARCIAL -> MSG_JA_APROVADO;
                default -> OrcamentoService.MSG_ALTERADO;
            });
        }
        return executar(o, aprovacao);
    }

    private record Simulacao(List<Orcamento.Item> itens, Map<String, Dentista> dentistas, Orcamento.Pagamento pagamento,
                             LocalDate dataResposta, long total, List<CalculoOrcamento.Vencimento> vencimentos) {}

    /** Passo 1: tudo conferido, nada gravado. */
    private Simulacao validar(Orcamento o, OrcamentoDTOs.Aprovar pedido, boolean totalObrigatorio) {
        if (o.getStatus() == StatusOrcamentoEnum.APROVADO || o.getStatus() == StatusOrcamentoEnum.APROVADO_PARCIAL) {
            throw conflito(MSG_JA_APROVADO);
        }
        if (o.getStatus() != StatusOrcamentoEnum.ENVIADO) {
            throw conflito(OrcamentoService.MSG_SITUACAO);
        }
        Paciente paciente = orcamentos.paciente(o.getPacienteId(), o.getClinicaId());
        if (o.getSucessorId() != null) {
            throw conflito(OrcamentoService.MSG_COM_SUCESSOR);
        }
        if (pedido == null || pedido.revisao() == null) {
            throw new CampoInvalidoException("revisao", "Informe a revisão do orçamento.");
        }
        if (!pedido.revisao().equals(o.getRevisao())) {
            throw conflito(OrcamentoService.MSG_ALTERADO);
        }
        LocalDate resposta = pedido.dataResposta();
        LocalDate hoje = FusoBrasil.hoje();
        LocalDate limite = o.getValidade().isBefore(hoje) ? o.getValidade() : hoje;
        if (resposta == null || resposta.isBefore(FusoGravacao.noBrasil(o.getEnviadoEm()).toLocalDate()) || resposta.isAfter(limite)) {
            throw new CampoInvalidoException("dataResposta",
                    "A data da resposta deve ficar entre o dia do envio e o último dia da validade, sem passar de hoje.");
        }

        List<String> pedidos = pedido.itensAprovados();
        Set<String> escolhidos = pedidos == null ? Set.of() : new HashSet<>(pedidos);
        List<Orcamento.Item> itens = o.getItens().stream().filter(i -> escolhidos.contains(i.getId())).toList();
        if (pedidos == null || pedidos.isEmpty() || escolhidos.size() != pedidos.size() || itens.size() != pedidos.size()) {
            throw new CampoInvalidoException("itensAprovados", "Escolha ao menos um item deste orçamento, sem repetição.");
        }

        String clinicaId = o.getClinicaId();
        boolean soConvenio = paciente.getTipoPaciente() == Paciente.TipoPaciente.CONVENIO;
        Map<String, Dentista> dentistas = porId(Dentista.class, itens.stream().map(Orcamento.Item::getDentistaId).toList(),
                Dentista::getId, clinicaId);
        Map<String, Convenio> convenios = porId(Convenio.class, itens.stream().map(Orcamento.Item::getConvenioId).toList(),
                Convenio::getId, clinicaId);
        Set<String> disponiveis = orcamentos.idsDisponiveis(itens.stream().map(Orcamento.Item::getProcedimentoOrigemId)
                .filter(i -> i != null).toList(), o.getPacienteId(), clinicaId);
        for (Orcamento.Item item : itens) {
            String campo = "itens[" + o.getItens().indexOf(item) + "].";
            if (!dentistas.containsKey(item.getDentistaId())) {
                throw new CampoInvalidoException(campo + "dentistaId", "Selecione o profissional.");
            }
            if (item.getConvenioId() == null) {
                if (soConvenio) {
                    throw new CampoInvalidoException(campo + "convenioId", OrcamentoService.MSG_PARTICULAR);
                }
            } else {
                Convenio convenio = convenios.get(item.getConvenioId());
                if (convenio == null) {
                    throw new CampoInvalidoException(campo + "convenioId", "Convênio não encontrado.");
                }
                if (!Boolean.TRUE.equals(convenio.getAtivo())) {
                    throw new CampoInvalidoException(campo + "convenioId", VinculoClinicaValidator.MSG_CONVENIO_INATIVO);
                }
            }
            if (item.getProcedimentoOrigemId() != null && !disponiveis.contains(item.getProcedimentoOrigemId())) {
                throw conflito(indisponivel(item));
            }
        }

        // O líquido de cada item é o gravado no envio; o desconto não é recalculado
        long total = itens.stream().filter(i -> i.getConvenioId() == null).mapToLong(Orcamento.Item::getLiquidoCentavos).sum();
        Orcamento.Pagamento pagamento = null;
        List<CalculoOrcamento.Vencimento> vencimentos = List.of();
        if (total > 0) {
            pagamento = conferirPagamento(pedido.pagamento(), resposta);
            vencimentos = CalculoOrcamento.planejar(itens.stream().map(i -> new CalculoOrcamento.ItemCalculado(i.getId(),
                            i.getValorCentavos(), i.getDescontoCentavos(), i.getLiquidoCentavos(), i.getConvenioId() != null)).toList(),
                    new CalculoOrcamento.Pagamento(pagamento.getEntradaCentavos(), pagamento.getVencimentoEntrada(),
                            pagamento.getNumeroParcelas(), pagamento.getPrimeiroVencimento()));
        }
        if (totalObrigatorio && pedido.totalEsperadoCentavos() == null) {
            throw new CampoInvalidoException("totalEsperadoCentavos", "Informe o total conferido.");
        }
        if (pedido.totalEsperadoCentavos() != null && pedido.totalEsperadoCentavos() != total) {
            throw conflito(MSG_TOTAL);
        }
        return new Simulacao(itens, dentistas, pagamento, resposta, total, vencimentos);
    }

    private static Orcamento.Pagamento conferirPagamento(Orcamento.Pagamento p, LocalDate resposta) {
        if (p == null) {
            throw new CampoInvalidoException("pagamento", "Informe as condições de pagamento.");
        }
        if (p.getNumeroParcelas() == null) {
            throw new CampoInvalidoException("pagamento.numeroParcelas", "Informe o número de parcelas.");
        }
        if (p.getFormaPagamento() == null) {
            throw new CampoInvalidoException("pagamento.formaPagamento", "Informe a forma de pagamento.");
        }
        Orcamento.Pagamento pagamento = p.toBuilder()
                .entradaCentavos(p.getEntradaCentavos() == null ? 0L : p.getEntradaCentavos()).build();
        boolean comEntrada = pagamento.getEntradaCentavos() > 0;
        if (!comEntrada) {
            pagamento.setVencimentoEntrada(null);
        }
        String antes = "O vencimento não pode ser anterior à data da resposta.";
        if (comEntrada && pagamento.getVencimentoEntrada() != null && pagamento.getVencimentoEntrada().isBefore(resposta)) {
            throw new CampoInvalidoException("pagamento.vencimentoEntrada", antes);
        }
        if (pagamento.getPrimeiroVencimento() != null && pagamento.getPrimeiroVencimento().isBefore(resposta)) {
            throw new CampoInvalidoException("pagamento.primeiroVencimento", antes);
        }
        if (comEntrada && pagamento.getVencimentoEntrada() != null && pagamento.getPrimeiroVencimento() != null
                && pagamento.getPrimeiroVencimento().isBefore(pagamento.getVencimentoEntrada())) {
            throw new CampoInvalidoException("pagamento.primeiroVencimento",
                    "O primeiro vencimento das parcelas não pode ser anterior ao da entrada.");
        }
        return pagamento;
    }

    /** Passo 2: monta o diário, com todos os ids e valores já definidos. */
    private AprovacaoOrcamento planejar(Orcamento o, Simulacao s) {
        LocalDateTime agora = agora();
        AprovacaoOrcamento aprovacao = AprovacaoOrcamento.builder()
                .id(new ObjectId().toHexString()).por(OrcamentoService.eu()).dataResposta(s.dataResposta())
                .pagamento(s.pagamento()).totalCentavos(s.total())
                .fase(FaseAprovacaoEnum.AVANCANDO).trava(UUID.randomUUID().toString()).travaEm(agora)
                .build();
        Map<String, Procedimento> origens = porId(Procedimento.class, s.itens().stream()
                .map(Orcamento.Item::getProcedimentoOrigemId).toList(), Procedimento::getId, o.getClinicaId());

        for (Orcamento.Item item : s.itens()) {
            Procedimento anterior = item.getProcedimentoOrigemId() == null ? null : origens.get(item.getProcedimentoOrigemId());
            if (item.getProcedimentoOrigemId() != null && anterior == null) {
                throw conflito(indisponivel(item));
            }
            List<CalculoOrcamento.Vencimento> doItem = s.vencimentos().stream()
                    .filter(v -> v.divisao().stream().anyMatch(d -> d.itemId().equals(item.getId()))).toList();
            Procedimento p = Procedimento.builder()
                    .id(anterior == null ? new ObjectId().toHexString() : anterior.getId())
                    .clinicaId(o.getClinicaId()).pacienteId(o.getPacienteId())
                    .nomeProcedimento(item.getNomeProcedimento()).descricao(item.getDescricao()).dente(item.getDente())
                    .faces(item.getFaces()).regiao(item.getRegiao()).dentistaId(item.getDentistaId())
                    .convenioId(item.getConvenioId()).valor(reais(item.getLiquidoCentavos()))
                    .status(StatusProcedimentoEnum.ORCADO).sessaoAtual(1)
                    .orcamentoId(o.getId()).orcamentoNumero(o.getNumero()).aprovadoEm(agora)
                    // A conversão conta no mês do envio
                    .createdAt(o.getEnviadoEm()).updatedAt(agora)
                    .build();
            if (!doItem.isEmpty()) {
                p.setTipoPagamento(tipo(doItem.size()));
                p.setFormaPagamento(s.pagamento().getFormaPagamento());
                p.setNumeroParcelas(doItem.size());
                p.setDataPrimeiroPagamento(doItem.get(0).vencimento());
            }
            // Quem mantém o dentista mantém o retrato que tinha, inclusive o ajuste manual
            if (anterior != null && item.getDentistaId().equals(anterior.getDentistaId())) {
                p.setPercentualComissaoAplicado(anterior.getPercentualComissaoAplicado());
                p.setValorFixoComissaoCentavos(anterior.getValorFixoComissaoCentavos());
                p.setOrigemPercentualComissao(anterior.getOrigemPercentualComissao());
            } else {
                var regra = RegraComissaoResolver.resolver(s.dentistas().get(item.getDentistaId()), item.getNomeProcedimento());
                p.setPercentualComissaoAplicado(regra.percentual());
                p.setValorFixoComissaoCentavos(regra.valorFixo());
                p.setOrigemPercentualComissao(regra.origem());
            }
            aprovacao.getItens().add(new AprovacaoOrcamento.Item(item.getId(), p, anterior));
        }

        Map<String, Procedimento> porItem = aprovacao.getItens().stream()
                .collect(Collectors.toMap(AprovacaoOrcamento.Item::getItemId, AprovacaoOrcamento.Item::getPlanejado));
        for (CalculoOrcamento.Vencimento v : s.vencimentos()) {
            for (CalculoOrcamento.Divisao d : v.divisao()) {
                aprovacao.getContas().add(new AprovacaoOrcamento.Conta(d.itemId(),
                        conta(o, porItem.get(d.itemId()), v, d, s.pagamento(), agora)));
            }
        }
        return aprovacao;
    }

    private static ContaReceber conta(Orcamento o, Procedimento p, CalculoOrcamento.Vencimento v, CalculoOrcamento.Divisao d,
                                      Orcamento.Pagamento pagamento, LocalDateTime agora) {
        String parcela = v.parcela() == 0 ? "entrada" : "parcela " + v.parcela() + " de " + v.parcelas();
        return ContaReceber.builder()
                .id(new ObjectId().toHexString()).clinicaId(o.getClinicaId()).pacienteId(o.getPacienteId())
                .procedimentoId(p.getId()).geradaDoProcedimentoId(p.getId())
                .descricao("Orçamento " + o.getNumero() + " · " + parcela + " · " + p.getNomeProcedimento().getLabel())
                .valorTotal(reais(d.valorCentavos())).valorPago(0.0)
                .formaPagamento(pagamento.getFormaPagamento()).tipoPagamento(tipo(d.parcelasDoItem()))
                .parcelaAtual(d.parcelaDoItem()).numeroParcelas(d.parcelasDoItem())
                .dataVencimento(v.vencimento()).status(StatusFinanceiroEnum.PENDENTE)
                .orcamentoId(o.getId()).orcamentoNumero(o.getNumero())
                .parcelaOrcamento(v.parcela()).parcelasOrcamento(v.parcelas())
                .dentistaId(p.getDentistaId())
                .percentualComissaoAplicado(p.getPercentualComissaoAplicado())
                .origemPercentualComissao(p.getOrigemPercentualComissao())
                .valorFixoComissaoCentavos(p.getValorFixoComissaoCentavos())
                .createdAt(agora).updatedAt(agora)
                .build();
    }

    // ───────────── passos 3 a 6 e devolução ─────────────

    /** Conflito que manda devolver o que a aprovação já fez, ou a correção já removeu. */
    private static final class Impedimento extends RuntimeException {
        Impedimento(String motivo) {
            super(motivo);
        }
    }

    private OrcamentoDTOs.Aprovado executar(Orcamento o, AprovacaoOrcamento a) {
        if (a.getFase() == FaseAprovacaoEnum.DEVOLVENDO) {
            throw devolverAprovacao(o, a);
        }
        try {
            reservarOrigens(o, a);
            criarProcedimentos(o, a);
            criarContas(o, a);
        } catch (Impedimento e) {
            a.setMotivo(e.getMessage());
            a.setFase(FaseAprovacaoEnum.DEVOLVENDO);
            exigirGravacao(o, a, Criteria.where("aprovacao.fase").is(FaseAprovacaoEnum.AVANCANDO),
                    new Update().set("aprovacao.fase", FaseAprovacaoEnum.DEVOLVENDO).set("aprovacao.motivo", e.getMessage()));
            throw devolverAprovacao(o, a);
        }
        concluir(o, a);
        versoes.mudou(o.getClinicaId());
        return new OrcamentoDTOs.Aprovado(orcamentos.consultar(o.getId()), new OrcamentoDTOs.ContasGeradas(a.getContas().size(),
                a.getContas().isEmpty() ? 0 : a.getTotalCentavos()));
    }

    /** Passo 3. */
    private void reservarOrigens(Orcamento o, AprovacaoOrcamento a) {
        Set<String> doDiario = idsDasContas(a);
        for (AprovacaoOrcamento.Item item : a.getItens()) {
            if (item.getAnterior() == null) {
                continue;
            }
            Procedimento p = item.getPlanejado();
            renovar(o, a);
            Query livre = procedimento(o, p.getId()).addCriteria(new Criteria().andOperator(
                    Criteria.where("status").is(StatusProcedimentoEnum.ORCADO).and("orcamentoId").is(null)
                            .and("updatedAt").is(item.getAnterior().getUpdatedAt()),
                    new Criteria().orOperator(Criteria.where(ProcedimentoService.TRAVA_CONTAS).is(null),
                            Criteria.where(ProcedimentoService.TRAVA_CONTAS).lt(LocalDateTime.now().minus(TRAVA_EXPIRA)))));
            if (mongoTemplate.updateFirst(livre, campos(p), Procedimento.class).getMatchedCount() == 0
                    && !mongoTemplate.exists(doOrcamento(o, p.getId()), Procedimento.class)) {
                throw new Impedimento(indisponivel(p));
            }
            // Depois de reservar: uma conta pode ter nascido no intervalo
            if (contasDe(o, List.of(p.getId())).stream().anyMatch(c -> !doDiario.contains(c.getId()))) {
                throw new Impedimento(indisponivel(p));
            }
        }
    }

    /** Passo 4. */
    private void criarProcedimentos(Orcamento o, AprovacaoOrcamento a) {
        for (AprovacaoOrcamento.Item item : a.getItens()) {
            if (item.getAnterior() == null) {
                renovar(o, a);
                inserir(item.getPlanejado(), item.getPlanejado().getId(), Procedimento.class, item.getPlanejado());
            }
        }
    }

    /** Passo 5. */
    private void criarContas(Orcamento o, AprovacaoOrcamento a) {
        Map<String, Procedimento> porItem = a.getItens().stream()
                .collect(Collectors.toMap(AprovacaoOrcamento.Item::getItemId, AprovacaoOrcamento.Item::getPlanejado));
        for (AprovacaoOrcamento.Conta c : a.getContas()) {
            renovar(o, a);
            inserir(c.getPlanejada(), c.getPlanejada().getId(), ContaReceber.class, porItem.get(c.getItemId()));
        }
    }

    /** Com o id do diário: se ele já existe, o passo foi feito; senão o conflito é com outro documento. */
    private <T> void inserir(T documento, String id, Class<T> tipo, Procedimento p) {
        try {
            mongoTemplate.insert(documento);
        } catch (DuplicateKeyException e) {
            if (!existe(id, tipo)) {
                throw new Impedimento(indisponivel(p));
            }
        }
    }

    /** Passo 6. Não depende da revisão: o envio de uma cópia pode tê-la incrementado. */
    private void concluir(Orcamento o, AprovacaoOrcamento a) {
        Map<String, String> procedimentos = a.getItens().stream()
                .collect(Collectors.toMap(AprovacaoOrcamento.Item::getItemId, i -> i.getPlanejado().getId()));
        o.getItens().forEach(i -> {
            i.setAprovado(procedimentos.containsKey(i.getId()));
            i.setProcedimentoId(procedimentos.get(i.getId()));
        });
        StatusOrcamentoEnum status = procedimentos.size() == o.getItens().size()
                ? StatusOrcamentoEnum.APROVADO : StatusOrcamentoEnum.APROVADO_PARCIAL;
        Orcamento.Evento evento = new Orcamento.Evento(EventoOrcamentoEnum.APROVADO, a.getPor(), null, null, null);
        evento.setTotalCentavos(a.getTotalCentavos());
        exigirGravacao(o, a, Criteria.where("aprovacao.fase").is(FaseAprovacaoEnum.AVANCANDO), new Update()
                .set("status", status).set("itens", o.getItens())
                .set("resposta", new Orcamento.Resposta(a.getDataResposta(), null, null, a.getPor()))
                .push("historico", evento));
    }

    /** Sempre termina em exceção: 409 com o que causou o conflito. */
    private ResponseStatusException devolverAprovacao(Orcamento o, AprovacaoOrcamento a) {
        Map<String, ContaReceber> removidas = new HashMap<>();
        for (AprovacaoOrcamento.Conta c : a.getContas()) {
            renovar(o, a);
            ContaReceber atual = mongoTemplate.findOne(porId(o, c.getPlanejada().getId()), ContaReceber.class);
            if (atual != null && (movimento(o, List.of(atual)) != null || !remover(atual))) {
                log.error("Devolução da aprovação do orçamento {} parada: a conta {} tem movimento.", o.getId(), atual.getId());
                soltar(o, a);
                throw conflito("A aprovação não pôde ser devolvida: há conta com pagamento ou cobrança. "
                        + "Resolva no financeiro e conclua novamente.");
            }
            if (atual != null) {
                removidas.put(atual.getId(), atual);
            }
        }
        recriarContasCobradas(o, a, removidas);
        for (AprovacaoOrcamento.Item item : a.getItens()) {
            renovar(o, a);
            String id = item.getPlanejado().getId();
            if (item.getAnterior() == null) {
                mongoTemplate.remove(doOrcamento(o, id), Procedimento.class);
            } else {
                mongoTemplate.updateFirst(doOrcamento(o, id), campos(item.getAnterior()), Procedimento.class);
            }
        }
        exigirGravacao(o, a, Criteria.where("aprovacao.fase").is(FaseAprovacaoEnum.DEVOLVENDO),
                new Update().set("status", StatusOrcamentoEnum.ENVIADO).unset("aprovacao"));
        versoes.mudou(o.getClinicaId());
        return conflito(a.getMotivo());
    }

    /**
     * Cobrança ou nota emitida enquanto as contas eram removidas: a conta volta, com o mesmo id, e a devolução para
     * antes de mexer nos procedimentos. Vale também na retomada, quando a conta já não está à mão.
     */
    private void recriarContasCobradas(Orcamento o, AprovacaoOrcamento a, Map<String, ContaReceber> removidas) {
        boolean recriou = false;
        for (AprovacaoOrcamento.Conta c : a.getContas()) {
            String id = c.getPlanejada().getId();
            if (documentos(o, List.of(id)) != null && !existe(id, ContaReceber.class)) {
                renovar(o, a);
                mongoTemplate.insert(removidas.getOrDefault(id, c.getPlanejada()));
                recriou = true;
            }
        }
        if (recriou) {
            log.error("Devolução da aprovação do orçamento {} parada: cobrança ou nota emitida durante a devolução.", o.getId());
            soltar(o, a);
            throw conflito("A aprovação não pôde ser devolvida: há conta com cobrança ou nota fiscal. "
                    + "Resolva no financeiro e conclua novamente.");
        }
    }

    // ───────────── desfazer ─────────────

    public OrcamentoDTOs.Detalhe desfazer(String id) {
        Orcamento o = orcamentos.daClinica(id);
        if (o.getStatus() == StatusOrcamentoEnum.DESFAZENDO) {
            return corrigir(o, assumir(o));
        }
        AprovacaoOrcamento a = o.getAprovacao();
        if (a == null || (o.getStatus() != StatusOrcamentoEnum.APROVADO && o.getStatus() != StatusOrcamentoEnum.APROVADO_PARCIAL)) {
            throw conflito(OrcamentoService.MSG_SITUACAO);
        }
        if (o.getSucessorId() != null) {
            throw conflito(MSG_ENVIADOS_EM_OUTRO);
        }

        // Passo 1: bloqueios e leitura do que existe agora
        List<ContaReceber> contas = mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(o.getClinicaId())
                .and("id").in(idsDasContas(a))), ContaReceber.class);
        List<Procedimento> procedimentos = mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(o.getClinicaId())
                .and("id").in(idsDosProcedimentos(a))), Procedimento.class);
        String bloqueio = bloqueio(o, a, contas, idsDosProcedimentos(a));
        if (bloqueio == null && procedimentos.stream().anyMatch(p -> p.getStatus() != StatusProcedimentoEnum.ORCADO
                || !o.getId().equals(p.getOrcamentoId()))) {
            bloqueio = MSG_SITUACAO_PROCEDIMENTO;
        }
        if (bloqueio != null) {
            throw conflito(bloqueio);
        }

        // Passo 2: a cópia integral é o que permite refazer
        a.setCorrecao(new AprovacaoOrcamento.Correcao(OrcamentoService.eu(), o.getStatus(), contas, procedimentos));
        a.setFase(FaseAprovacaoEnum.AVANCANDO);
        a.setTrava(UUID.randomUUID().toString());
        a.setTravaEm(agora());
        a.setMotivo(null);
        boolean gravou = gravar(o, Criteria.where("status").is(o.getStatus()).and("revisao").is(o.getRevisao())
                .and("sucessorId").is(null), new Update().set("status", StatusOrcamentoEnum.DESFAZENDO).set("aprovacao", a));
        if (!gravou) {
            Orcamento atual = orcamentos.daClinica(id);
            throw conflito(atual.getSucessorId() != null ? MSG_ENVIADOS_EM_OUTRO : OrcamentoService.MSG_ALTERADO);
        }
        return corrigir(o, a);
    }

    private OrcamentoDTOs.Detalhe corrigir(Orcamento o, AprovacaoOrcamento a) {
        if (a.getFase() == FaseAprovacaoEnum.DEVOLVENDO) {
            throw refazerAprovacao(o, a);
        }
        try {
            removerContas(o, a);
            removerProcedimentos(o, a);
            // Passo 5: com tudo removido, o que surgiu no intervalo aparece
            // Os de origem já voltaram a ser "Orçado" comum: consulta e conta nova deles não impedem
            String bloqueio = bloqueio(o, a, List.of(), a.getItens().stream().filter(i -> i.getAnterior() == null)
                    .map(i -> i.getPlanejado().getId()).toList());
            if (bloqueio != null) {
                throw new Impedimento(bloqueio);
            }
        } catch (Impedimento e) {
            a.setMotivo(e.getMessage());
            a.setFase(FaseAprovacaoEnum.DEVOLVENDO);
            exigirGravacao(o, a, Criteria.where("aprovacao.fase").is(FaseAprovacaoEnum.AVANCANDO),
                    new Update().set("aprovacao.fase", FaseAprovacaoEnum.DEVOLVENDO).set("aprovacao.motivo", e.getMessage()));
            throw refazerAprovacao(o, a);
        }

        // Passo 6
        o.getItens().forEach(i -> {
            i.setAprovado(null);
            i.setProcedimentoId(null);
        });
        Orcamento.Evento evento = new Orcamento.Evento(EventoOrcamentoEnum.APROVACAO_DESFEITA, a.getCorrecao().getPor(), null, null, null);
        evento.setAprovadoPor(a.getPor());
        evento.setTotalCentavos(a.getTotalCentavos());
        exigirGravacao(o, a, Criteria.where("aprovacao.fase").is(FaseAprovacaoEnum.AVANCANDO), new Update()
                .set("status", StatusOrcamentoEnum.ENVIADO).set("itens", o.getItens())
                .unset("aprovacao").unset("resposta").push("historico", evento));
        versoes.mudou(o.getClinicaId());
        idsDasContas(a).forEach(c -> comissoes.conciliarContaSemFalhar(o.getClinicaId(), c));
        idsDosProcedimentos(a).forEach(p -> comissoes.conciliarProcedimentoSemFalhar(o.getClinicaId(), p));
        return orcamentos.consultar(o.getId());
    }

    /** Passo 3. */
    private void removerContas(Orcamento o, AprovacaoOrcamento a) {
        for (ContaReceber copia : a.getCorrecao().getContas()) {
            renovar(o, a);
            if (!remover(copia) && existe(copia.getId(), ContaReceber.class)) {
                ContaReceber atual = mongoTemplate.findOne(porId(o, copia.getId()), ContaReceber.class);
                String motivo = atual == null ? null : movimento(o, List.of(atual));
                throw new Impedimento(motivo != null ? motivo : MSG_CONTA_MUDOU);
            }
        }
    }

    /** Passo 4: os criados pela aprovação saem; os de origem voltam ao que eram. */
    private void removerProcedimentos(Orcamento o, AprovacaoOrcamento a) {
        for (AprovacaoOrcamento.Item item : a.getItens()) {
            renovar(o, a);
            String id = item.getPlanejado().getId();
            // Sem contas sendo geradas neste instante, como na reserva
            Query orcado = doOrcamento(o, id).addCriteria(new Criteria().andOperator(
                    Criteria.where("status").is(StatusProcedimentoEnum.ORCADO),
                    new Criteria().orOperator(Criteria.where(ProcedimentoService.TRAVA_CONTAS).is(null),
                            Criteria.where(ProcedimentoService.TRAVA_CONTAS).lt(LocalDateTime.now().minus(TRAVA_EXPIRA)))));
            long feitos = item.getAnterior() == null
                    ? mongoTemplate.remove(orcado, Procedimento.class).getDeletedCount()
                    : mongoTemplate.updateFirst(orcado, campos(item.getAnterior()), Procedimento.class).getMatchedCount();
            // Sem o vínculo, o passo já tinha sido feito
            if (feitos == 0 && mongoTemplate.exists(doOrcamento(o, id), Procedimento.class)) {
                throw new Impedimento(MSG_SITUACAO_PROCEDIMENTO);
            }
        }
    }

    /** Recria o que a correção removeu, com os mesmos ids. Sempre termina em exceção: 409 com o motivo. */
    private ResponseStatusException refazerAprovacao(Orcamento o, AprovacaoOrcamento a) {
        AprovacaoOrcamento.Correcao correcao = a.getCorrecao();
        Set<String> deOrigem = a.getItens().stream().filter(i -> i.getAnterior() != null)
                .map(i -> i.getPlanejado().getId()).collect(Collectors.toSet());
        for (Procedimento copia : correcao.getProcedimentos()) {
            renovar(o, a);
            if (deOrigem.contains(copia.getId())) {
                // Só o que a correção mudou: a situação que a clínica alterou no intervalo fica
                mongoTemplate.updateFirst(procedimento(o, copia.getId()).addCriteria(Criteria.where("orcamentoId").is(null)),
                        campos(copia), Procedimento.class);
            } else if (!existe(copia.getId(), Procedimento.class)) {
                mongoTemplate.insert(copia);
            }
        }
        for (ContaReceber copia : correcao.getContas()) {
            renovar(o, a);
            if (!existe(copia.getId(), ContaReceber.class)) {
                try {
                    mongoTemplate.insert(copia);
                } catch (DuplicateKeyException e) {
                    soltar(o, a);
                    throw conflito("Há outra conta para um dos procedimentos. Exclua-a no financeiro e conclua novamente.");
                }
            }
        }
        exigirGravacao(o, a, Criteria.where("aprovacao.fase").is(FaseAprovacaoEnum.DEVOLVENDO), new Update()
                .set("status", correcao.getStatusAnterior()).unset("aprovacao.correcao").unset("aprovacao.motivo")
                .unset("aprovacao.trava").unset("aprovacao.travaEm"));
        versoes.mudou(o.getClinicaId());
        return conflito(a.getMotivo());
    }

    // ───────────── bloqueios ─────────────

    /** O que impede desfazer (seção 5.4). {@code contas} são as que ainda existem, para olhar os recebimentos. */
    private String bloqueio(Orcamento o, AprovacaoOrcamento a, List<ContaReceber> contas, List<String> procedimentos) {
        String movimento = movimento(o, contas);
        if (movimento != null) {
            return movimento;
        }
        Set<String> doDiario = idsDasContas(a);
        // As notas e as cobranças valem até para a conta que a clínica já excluiu
        String documentos = documentos(o, doDiario);
        if (documentos != null) {
            return documentos;
        }
        if (mongoTemplate.exists(Query.query(Criteria.where("clinicaId").is(o.getClinicaId())
                .and("procedimentoId").in(procedimentos).and("status").ne(StatusAgendamentoEnum.CANCELADO)), Agendamento.class)) {
            return MSG_CONSULTA;
        }
        if (contasDe(o, procedimentos).stream().anyMatch(c -> !doDiario.contains(c.getId()))) {
            return MSG_CONTA_MANUAL;
        }
        return null;
    }

    private String movimento(Orcamento o, List<ContaReceber> contas) {
        boolean recebeu = contas.stream().anyMatch(c -> c.getStatus() == StatusFinanceiroEnum.PAGO
                || RecebimentosContaReceber.dinheiro(c.getValorPago()).compareTo(BigDecimal.ZERO) != 0
                || c.getValorGlosado() != null || preenchida(c.getRecebimentos())
                || preenchida(c.getAsaasPagamentosBaixados()) || preenchida(c.getAsaasPagamentosEstornados()));
        if (recebeu) {
            return MSG_RECEBIMENTO;
        }
        return contas.isEmpty() ? null : documentos(o, contas.stream().map(ContaReceber::getId).toList());
    }

    private String documentos(Orcamento o, java.util.Collection<String> contaIds) {
        Criteria daConta = Criteria.where("clinicaId").is(o.getClinicaId()).and("contaReceberId").in(contaIds);
        if (mongoTemplate.exists(Query.query(daConta), AsaasNotaFiscal.class)) {
            return MSG_NOTA;
        }
        Query cobranca = Query.query(Criteria.where("clinicaId").is(o.getClinicaId()).and("contaReceberId").in(contaIds)
                .and("status").ne(StatusCobrancaAsaasEnum.REMOVIDA));
        return mongoTemplate.exists(cobranca, AsaasCobrancaPaciente.class) ? MSG_COBRANCA : null;
    }

    private static boolean preenchida(List<?> lista) {
        return lista != null && !lista.isEmpty();
    }

    // ───────────── trava e gravação do orçamento ─────────────

    /** A retomada só assume a trava expirada. */
    private AprovacaoOrcamento assumir(Orcamento o) {
        AprovacaoOrcamento a = o.getAprovacao();
        String trava = UUID.randomUUID().toString();
        Criteria livre = new Criteria().andOperator(Criteria.where("status").is(o.getStatus()).and("aprovacao.id").is(a.getId()),
                new Criteria().orOperator(Criteria.where("aprovacao.travaEm").is(null),
                        Criteria.where("aprovacao.travaEm").lt(agora().minus(TRAVA_EXPIRA))));
        if (!gravar(o, livre, new Update().set("aprovacao.trava", trava).set("aprovacao.travaEm", agora()))) {
            throw conflito(MSG_EM_ANDAMENTO);
        }
        // Relido: quem tinha a trava pode ter avançado a fase
        a = orcamentos.daClinica(o.getId()).getAprovacao();
        a.setTrava(trava);
        return a;
    }

    /** Antes de cada gravação: se a trava não é mais deste pedido, ele para. */
    private void renovar(Orcamento o, AprovacaoOrcamento a) {
        exigirGravacao(o, a, null, new Update().set("aprovacao.travaEm", agora()));
    }

    private void soltar(Orcamento o, AprovacaoOrcamento a) {
        exigirGravacao(o, a, null, new Update().unset("aprovacao.travaEm"));
    }

    private void exigirGravacao(Orcamento o, AprovacaoOrcamento a, Criteria condicao, Update update) {
        Criteria minha = Criteria.where("aprovacao.id").is(a.getId()).and("aprovacao.trava").is(a.getTrava());
        if (!gravar(o, condicao == null ? minha : new Criteria().andOperator(minha, condicao), update)) {
            throw conflito(MSG_EM_ANDAMENTO);
        }
    }

    private boolean gravar(Orcamento o, Criteria condicao, Update update) {
        update.inc("revisao", 1).set("updatedAt", LocalDateTime.now());
        Query query = Query.query(Criteria.where("id").is(o.getId()).and("clinicaId").is(o.getClinicaId())).addCriteria(condicao);
        return mongoTemplate.updateFirst(query, update, Orcamento.class).getMatchedCount() > 0;
    }

    // ───────────── apoio ─────────────

    /** Os campos que a aprovação altera num procedimento; vazio sai do documento. */
    private static Update campos(Procedimento p) {
        Update u = new Update();
        Map<String, Object> valores = new HashMap<>();
        valores.put("nomeProcedimento", p.getNomeProcedimento());
        valores.put("descricao", p.getDescricao());
        valores.put("dente", p.getDente());
        valores.put("faces", p.facesInformadas());
        valores.put("regiao", p.getRegiao());
        valores.put("dentistaId", p.getDentistaId());
        valores.put("convenioId", p.getConvenioId());
        valores.put("valor", p.getValor());
        valores.put("tipoPagamento", p.getTipoPagamento());
        valores.put("formaPagamento", p.getFormaPagamento());
        valores.put("numeroParcelas", p.getNumeroParcelas());
        valores.put("dataPrimeiroPagamento", p.getDataPrimeiroPagamento());
        valores.put("percentualComissaoAplicado", p.getPercentualComissaoAplicado());
        valores.put("origemPercentualComissao", p.getOrigemPercentualComissao());
        valores.put("valorFixoComissaoCentavos", p.getValorFixoComissaoCentavos());
        valores.put("orcamentoId", p.getOrcamentoId());
        valores.put("orcamentoNumero", p.getOrcamentoNumero());
        valores.put("aprovadoEm", p.getAprovadoEm());
        valores.put("updatedAt", p.getUpdatedAt());
        valores.forEach((campo, valor) -> {
            if (valor == null) {
                u.unset(campo);
            } else {
                u.set(campo, valor);
            }
        });
        return u;
    }

    /** Só a conta como foi lida e sem recebimento. */
    private boolean remover(ContaReceber lida) {
        Query q = RecebimentosContaReceber.comoFoiLida(lida).addCriteria(new Criteria().orOperator(
                Criteria.where("recebimentos").is(null), Criteria.where("recebimentos").size(0)));
        return mongoTemplate.remove(q, ContaReceber.class).getDeletedCount() > 0;
    }

    private boolean existe(String id, Class<?> tipo) {
        return mongoTemplate.exists(Query.query(Criteria.where("id").is(id)), tipo);
    }

    private static Query porId(Orcamento o, String id) {
        return Query.query(Criteria.where("id").is(id).and("clinicaId").is(o.getClinicaId()));
    }

    private static Query procedimento(Orcamento o, String id) {
        return porId(o, id);
    }

    private static Query doOrcamento(Orcamento o, String procedimentoId) {
        return Query.query(Criteria.where("id").is(procedimentoId).and("clinicaId").is(o.getClinicaId())
                .and("orcamentoId").is(o.getId()));
    }

    private List<ContaReceber> contasDe(Orcamento o, List<String> procedimentoIds) {
        return mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(o.getClinicaId())
                .and("procedimentoId").in(procedimentoIds)), ContaReceber.class);
    }

    private <T> Map<String, T> porId(Class<T> tipo, List<String> ids, Function<T, String> id, String clinicaId) {
        List<String> pedidos = ids.stream().filter(i -> i != null).distinct().toList();
        if (pedidos.isEmpty()) {
            return Map.of();
        }
        return mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(clinicaId).and("id").in(pedidos)), tipo).stream()
                .collect(Collectors.toMap(id, Function.identity()));
    }

    private static Set<String> idsDasContas(AprovacaoOrcamento a) {
        return a.getContas().stream().map(c -> c.getPlanejada().getId()).collect(Collectors.toSet());
    }

    private static List<String> idsDosProcedimentos(AprovacaoOrcamento a) {
        return new ArrayList<>(a.getItens().stream().map(i -> i.getPlanejado().getId()).toList());
    }

    private static String indisponivel(Orcamento.Item item) {
        return indisponivel(item.getNomeProcedimento().getLabel(), item.getDente());
    }

    private static String indisponivel(Procedimento p) {
        return indisponivel(p.getNomeProcedimento().getLabel(), p.getDente());
    }

    static String indisponivel(String procedimento, String dente) {
        return "O procedimento " + procedimento + (dente == null ? "" : ", dente " + dente + ",")
                + " foi alterado ou já tem conta a receber. Crie uma nova versão.";
    }

    private static TipoPagamentoProcedimentoEnum tipo(int parcelas) {
        return parcelas > 1 ? TipoPagamentoProcedimentoEnum.PARCELADO : TipoPagamentoProcedimentoEnum.A_VISTA;
    }

    private static double reais(long centavos) {
        return BigDecimal.valueOf(centavos, 2).doubleValue();
    }

    private static LocalDateTime agora() {
        return LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
    }

    private static ResponseStatusException conflito(String mensagem) {
        return new ResponseStatusException(HttpStatus.CONFLICT, mensagem);
    }
}
