package com.example.demo.service;

import com.example.demo.asaas.AsaasClient;
import com.example.demo.config.AsaasAsyncConfig;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.googlecalendar.ConexaoGoogleService;
import com.example.demo.model.AsaasCobranca;
import com.example.demo.model.AsaasWebhookEvento;
import com.example.demo.model.Assinatura;
import com.example.demo.model.Assinatura.CheckoutPendente;
import com.example.demo.repository.AsaasCobrancaRepository;
import com.example.demo.repository.AsaasWebhookEventoRepository;
import com.example.demo.repository.AssinaturaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Eventos do Asaas. Idempotência dupla: o índice único em {@code eventId} barra a reentrega, e o estado de cada
 * cobrança barra evento fora de ordem (atraso depois do pagamento, confirmação depois do estorno). O prazo pago é
 * calculado a partir da própria cobrança, então reprocessar dá sempre a mesma data.
 */
@Service
public class AsaasWebhookService {

    private static final Logger log = LoggerFactory.getLogger(AsaasWebhookService.class);

    static final String PAYMENT_CREATED = "PAYMENT_CREATED";
    static final String PAYMENT_CONFIRMED = "PAYMENT_CONFIRMED";
    static final String PAYMENT_RECEIVED = "PAYMENT_RECEIVED";
    static final String PAYMENT_OVERDUE = "PAYMENT_OVERDUE";
    static final String PAYMENT_REFUNDED = "PAYMENT_REFUNDED";
    static final String PAYMENT_CHARGEBACK_REQUESTED = "PAYMENT_CHARGEBACK_REQUESTED";
    static final String PAYMENT_DELETED = "PAYMENT_DELETED";
    static final String SUBSCRIPTION_INACTIVATED = "SUBSCRIPTION_INACTIVATED";
    static final String SUBSCRIPTION_DELETED = "SUBSCRIPTION_DELETED";
    private static final Set<String> TRATADOS = Set.of(PAYMENT_CREATED, PAYMENT_CONFIRMED, PAYMENT_RECEIVED, PAYMENT_OVERDUE,
            PAYMENT_REFUNDED, PAYMENT_CHARGEBACK_REQUESTED, PAYMENT_DELETED, SUBSCRIPTION_INACTIVATED, SUBSCRIPTION_DELETED);

    /** Evento já registrado e concluído (reentrega): nada a fazer. */
    public static final String DUPLICADO = "DUPLICADO";
    /** Outra entrega do mesmo evento ainda está processando: o controller recusa para o Asaas reenviar depois. */
    public static final String EM_ANDAMENTO = "EM_ANDAMENTO";

    private static final int TENTATIVAS = 5;
    /**
     * Acima do tempo que o Asaas espera a resposta (10s) e abaixo da primeira reentrega (30s): um processamento que caiu
     * sem conseguir marcar ERRO é retomado já na primeira reentrega.
     */
    static final Duration PROCESSANDO_ABANDONADO = Duration.ofSeconds(15);
    private static final long[] ESPERAS_REMOCAO_MS = {0, 5_000, 30_000};

    @Autowired
    private AsaasWebhookEventoRepository eventoRepository;
    @Autowired
    private AssinaturaRepository assinaturaRepository;
    @Autowired
    private AsaasCobrancaRepository cobrancaRepository;
    @Autowired
    private AsaasClient asaasClient;
    @Autowired
    private RelogioAssinatura relogio;
    @Autowired
    private MongoTemplate mongoTemplate;
    @Autowired
    @Qualifier(AsaasAsyncConfig.ASAAS_EXECUTOR)
    private Executor executor;
    @Autowired
    private ConexaoGoogleService conexaoGoogleService;

    private enum Reivindicacao { PROCESSAR, CONCLUIDO, EM_ANDAMENTO }

    record Pagamento(String id, String subscription, String customer, String billingType, BigDecimal valor, LocalDate vencimento,
                     String invoiceUrl, String bankSlipUrl, LocalDate pagoEm) {

        static Pagamento de(JsonNode p) {
            LocalDate pagoEm = data(p, "clientPaymentDate");
            if (pagoEm == null) pagoEm = data(p, "confirmedDate");
            if (pagoEm == null) pagoEm = data(p, "paymentDate");
            return new Pagamento(texto(p, "id"), texto(p, "subscription"), texto(p, "customer"), texto(p, "billingType"),
                    p.hasNonNull("value") ? p.get("value").decimalValue() : null, data(p, "dueDate"), texto(p, "invoiceUrl"),
                    texto(p, "bankSlipUrl"), pagoEm);
        }
    }

    private record Resultado(String resultado, String clinicaId, String assinaturaAntigaARemover, PlanoEnum planoContratado) {
        Resultado(String resultado, String clinicaId) {
            this(resultado, clinicaId, null, null);
        }
    }

    /**
     * Devolve o resultado gravado. Falha de banco sobe (o controller responde 500 e o Asaas reenvia); qualquer outro
     * erro fica registrado como ERRO e responde 200, para não travar a fila do Asaas.
     */
    public String receber(String eventId, String evento, JsonNode payment, JsonNode subscription) {
        Pagamento pagamento = payment != null && payment.isObject() ? Pagamento.de(payment) : null;
        String subscriptionId = pagamento != null ? pagamento.subscription()
                : subscription != null ? texto(subscription, "id") : null;
        String customer = pagamento != null ? pagamento.customer() : subscription != null ? texto(subscription, "customer") : null;

        Reivindicacao reivindicacao = reivindicar(eventId, evento, pagamento == null ? null : pagamento.id(), subscriptionId);
        if (reivindicacao == Reivindicacao.CONCLUIDO) {
            return DUPLICADO;
        }
        if (reivindicacao == Reivindicacao.EM_ANDAMENTO) {
            return EM_ANDAMENTO;
        }
        try {
            Resultado r = processar(evento, pagamento, subscriptionId, customer);
            concluir(eventId, r.resultado(), r.clinicaId(), null);
            if (r.assinaturaAntigaARemover() != null) {
                removerEmSegundoPlano(r.assinaturaAntigaARemover(), r.clinicaId());
            }
            if (r.planoContratado() != null && !r.planoContratado().googleAgenda()) {
                pausarGoogleSemFalhar(r.clinicaId());
            }
            return r.resultado();
        } catch (DataAccessException e) {
            marcarErroSemFalhar(eventId, "Falha temporária: " + e.getClass().getSimpleName());
            throw e;
        } catch (RuntimeException e) {
            log.error("Erro ao processar o evento {} ({}) do Asaas", eventId, evento, e);
            marcarErroSemFalhar(eventId, e.getClass().getSimpleName());
            return AsaasWebhookEvento.ERRO;
        }
    }

    // ───────────── idempotência do evento ─────────────

    /**
     * Grava o evento; se já existe, volta a processar o que terminou em ERRO ou ficou abandonado no meio. Um evento
     * ainda em processamento nunca é respondido como concluído: se aquela entrega cair, o pagamento se perderia.
     */
    private Reivindicacao reivindicar(String eventId, String evento, String paymentId, String subscriptionId) {
        try {
            eventoRepository.insert(AsaasWebhookEvento.builder()
                    .eventId(eventId)
                    .eventType(evento)
                    .asaasPaymentId(paymentId)
                    .asaasSubscriptionId(subscriptionId)
                    .resultado(AsaasWebhookEvento.PROCESSANDO)
                    .recebidoEm(relogio.agora())
                    .build());
            return Reivindicacao.PROCESSAR;
        } catch (DuplicateKeyException e) {
            Criteria retomavel = new Criteria().orOperator(
                    Criteria.where("resultado").is(AsaasWebhookEvento.ERRO),
                    Criteria.where("resultado").is(AsaasWebhookEvento.PROCESSANDO)
                            .and("recebidoEm").lt(relogio.agora().minus(PROCESSANDO_ABANDONADO)));
            Query query = Query.query(Criteria.where("eventId").is(eventId)).addCriteria(retomavel);
            Update update = new Update().set("resultado", AsaasWebhookEvento.PROCESSANDO)
                    .set("recebidoEm", relogio.agora()).unset("erroDetalhe");
            if (mongoTemplate.findAndModify(query, update, AsaasWebhookEvento.class) != null) {
                return Reivindicacao.PROCESSAR;
            }
            // ERRO aqui é a outra entrega falhando entre a nossa tentativa de retomar e esta leitura: não está concluído
            boolean concluido = eventoRepository.findByEventId(eventId)
                    .map(ev -> !AsaasWebhookEvento.PROCESSANDO.equals(ev.getResultado())
                            && !AsaasWebhookEvento.ERRO.equals(ev.getResultado()))
                    .orElse(false);
            return concluido ? Reivindicacao.CONCLUIDO : Reivindicacao.EM_ANDAMENTO;
        }
    }

    /** Plano sem Google Agenda: as conexões ativas da clínica param de sincronizar (o usuário reconecta se voltar ao Pro). */
    private void pausarGoogleSemFalhar(String clinicaId) {
        try {
            conexaoGoogleService.pausarDaClinica(clinicaId);
        } catch (RuntimeException e) {
            log.error("Falha ao pausar o Google Agenda da clínica {} após mudar de plano: {}", clinicaId, e.getMessage());
        }
    }

    private void concluir(String eventId, String resultado, String clinicaId, String erro) {
        Update update = new Update().set("resultado", resultado);
        if (clinicaId != null) {
            update.set("clinicaId", clinicaId);
        }
        if (erro != null) {
            update.set("erroDetalhe", erro);
        }
        mongoTemplate.updateFirst(Query.query(Criteria.where("eventId").is(eventId)), update, AsaasWebhookEvento.class);
    }

    private void marcarErroSemFalhar(String eventId, String detalhe) {
        try {
            concluir(eventId, AsaasWebhookEvento.ERRO, null, detalhe);
        } catch (RuntimeException e) {
            // banco fora: o registro fica PROCESSANDO e é retomado na próxima entrega depois de alguns minutos
        }
    }

    // ───────────── processamento ─────────────

    private Resultado processar(String evento, Pagamento pagamento, String subscriptionId, String customer) {
        if (!TRATADOS.contains(evento) || (evento.startsWith("PAYMENT_") && (pagamento == null || pagamento.id() == null))) {
            return new Resultado(AsaasWebhookEvento.IGNORADO_EVENTO_NAO_TRATADO, null);
        }
        for (int tentativa = 1; ; tentativa++) {
            try {
                return aplicar(evento, pagamento, subscriptionId, customer);
            } catch (OptimisticLockingFailureException | DuplicateKeyException e) {
                if (tentativa >= TENTATIVAS) {
                    throw e;
                }
            }
        }
    }

    private Resultado aplicar(String evento, Pagamento p, String subscriptionId, String customer) {
        Optional<Assinatura> porVigente = subscriptionId == null ? Optional.empty()
                : assinaturaRepository.findFirstByAsaasSubscriptionId(subscriptionId);
        Optional<Assinatura> encontrada = porVigente.isPresent() || subscriptionId == null ? porVigente
                : assinaturaRepository.findFirstByAssinaturaPendenteTrocaAsaasSubscriptionId(subscriptionId);
        if (encontrada.isEmpty()) {
            return desconhecida(evento, p, customer);
        }
        Assinatura a = encontrada.get();
        boolean vigente = porVigente.isPresent();
        LocalDate hoje = relogio.hoje();

        return switch (evento) {
            case PAYMENT_CREATED -> cobrancaCriada(a, p, vigente);
            case PAYMENT_CONFIRMED, PAYMENT_RECEIVED -> pagamentoConfirmado(a, p, vigente, PAYMENT_RECEIVED.equals(evento), hoje);
            case PAYMENT_OVERDUE -> cobrancaVencida(a, p, vigente, hoje);
            case PAYMENT_REFUNDED, PAYMENT_CHARGEBACK_REQUESTED -> pagamentoRevertido(a, p, vigente, evento, hoje);
            case PAYMENT_DELETED -> cobrancaRemovida(a, p, vigente);
            default -> assinaturaEncerrada(a, subscriptionId, vigente, hoje);
        };
    }

    /** Cobrança ou assinatura que não é a vigente nem a pendente de nenhuma clínica: só histórico, sem mudar acesso. */
    private Resultado desconhecida(String evento, Pagamento p, String customer) {
        Assinatura doCliente = customer == null ? null : assinaturaRepository.findFirstByAsaasCustomerId(customer).orElse(null);
        String clinicaId = doCliente == null ? null : doCliente.getClinicaId();
        if (doCliente != null && p != null) {
            AsaasCobranca cobranca = cobranca(clinicaId, p, null, null);
            if (PAYMENT_CONFIRMED.equals(evento) || PAYMENT_RECEIVED.equals(evento)) {
                log.warn("Pagamento {} confirmado numa assinatura que não é a vigente da clínica {}: conferir no painel do Asaas.",
                        p.id(), clinicaId);
                if (!cobranca.revertida()) {
                    cobranca.setStatus(PAYMENT_RECEIVED.equals(evento) ? AsaasCobranca.RECEIVED : AsaasCobranca.CONFIRMED);
                }
            } else if (cobranca.getStatus() == null) {
                cobranca.setStatus(AsaasCobranca.PENDING);
            }
            cobrancaRepository.save(cobranca);
        }
        return new Resultado(AsaasWebhookEvento.IGNORADO_ASSINATURA_DESCONHECIDA, clinicaId);
    }

    private Resultado cobrancaCriada(Assinatura a, Pagamento p, boolean vigente) {
        AsaasCobranca cobranca = cobranca(a.getClinicaId(), p, planoDa(a, vigente), cicloDa(a, vigente));
        if (cobranca.getStatus() == null) {
            cobranca.setStatus(AsaasCobranca.PENDING);
        }
        if (vigente) {
            // Criação chegando depois do pagamento não pode trazer de volta o link de uma fatura já quitada
            if (a.getStatus() == StatusAssinaturaEnum.ATIVA && p.invoiceUrl() != null && !cobranca.paga() && !cobranca.revertida()) {
                a.setUltimaInvoiceUrl(p.invoiceUrl());
            }
            if (p.vencimento() != null && (a.getProximoVencimento() == null || p.vencimento().isAfter(a.getProximoVencimento()))) {
                a.setProximoVencimento(p.vencimento());
            }
            salvar(a);
        }
        cobrancaRepository.save(cobranca);
        return new Resultado(AsaasWebhookEvento.PROCESSADO, a.getClinicaId());
    }

    private Resultado pagamentoConfirmado(Assinatura a, Pagamento p, boolean vigente, boolean recebido, LocalDate hoje) {
        AsaasCobranca existente = cobrancaRepository.findByAsaasPaymentId(p.id()).orElse(null);
        if (existente != null && existente.revertida()) {
            return new Resultado(AsaasWebhookEvento.IGNORADO_FORA_DE_ORDEM, a.getClinicaId());
        }
        if (existente != null && existente.paga()) {
            // O acesso já foi liberado por esta cobrança: RECEIVED depois de CONFIRMED só atualiza o status
            if (recebido && !AsaasCobranca.RECEIVED.equals(existente.getStatus())) {
                existente.setStatus(AsaasCobranca.RECEIVED);
                existente.setUpdatedAt(relogio.agora());
                cobrancaRepository.save(existente);
            }
            return new Resultado(AsaasWebhookEvento.PROCESSADO, a.getClinicaId());
        }

        LocalDate vencimentoSuspensao = null;
        if (a.getStatus() == StatusAssinaturaEnum.SUSPENSA && a.getUltimoAsaasPaymentId() != null) {
            vencimentoSuspensao = cobrancaRepository.findByAsaasPaymentId(a.getUltimoAsaasPaymentId())
                    .map(AsaasCobranca::getDueDate).orElse(null);
        }
        PlanoEnum plano = planoDa(a, vigente);
        CicloAssinaturaEnum ciclo = cicloDa(a, vigente);
        String antiga = liberarAcesso(a, p, vigente, ciclo, vencimentoSuspensao, hoje);
        PlanoEnum contratado = vigente ? null : a.getPlano();
        salvar(a);

        AsaasCobranca cobranca = cobranca(a.getClinicaId(), p, plano, ciclo);
        cobranca.setStatus(recebido ? AsaasCobranca.RECEIVED : AsaasCobranca.CONFIRMED);
        cobranca.setPaidAt(relogio.agora());
        cobrancaRepository.save(cobranca);
        return new Resultado(AsaasWebhookEvento.PROCESSADO, a.getClinicaId(), antiga, contratado);
    }

    /** Aplica o pagamento na assinatura; devolve a assinatura antiga do Asaas a remover quando o checkout pendente é promovido. */
    String liberarAcesso(Assinatura a, Pagamento p, boolean vigente, CicloAssinaturaEnum ciclo, LocalDate vencimentoSuspensao,
                         LocalDate hoje) {
        LocalDate pagoEm = p.pagoEm() != null ? p.pagoEm() : hoje;
        LocalDate base = p.vencimento() != null && p.vencimento().isAfter(pagoEm) ? p.vencimento() : pagoEm;
        LocalDate fim = ciclo.fimDoCiclo(base);
        // Primeiro pagamento durante o teste grátis: os dias que faltavam do teste entram de bônus
        if (a.getAcessoPagoAte() == null && a.getTrialFim() != null && pagoEm.isBefore(a.getTrialFim())) {
            fim = fim.plusDays(ChronoUnit.DAYS.between(pagoEm, a.getTrialFim()));
        }
        boolean sustentaOPeriodo = a.getAcessoPagoAte() == null || !fim.isBefore(a.getAcessoPagoAte());
        if (sustentaOPeriodo) {
            a.setAcessoPagoAte(fim);
            a.setUltimoAsaasPaymentId(p.id());
        }
        if (p.billingType() != null) {
            a.setBillingTypeAtual(p.billingType());
        }
        if (p.invoiceUrl() != null && p.invoiceUrl().equals(a.getUltimaInvoiceUrl())) {
            a.setUltimaInvoiceUrl(null);
        }

        if (!vigente) {
            CheckoutPendente pendente = a.getAssinaturaPendenteTroca();
            String antiga = a.getAsaasSubscriptionId();
            a.setAsaasSubscriptionId(pendente.getAsaasSubscriptionId());
            a.setPlano(pendente.getPlano());
            a.setCiclo(pendente.getCiclo());
            a.setAssinaturaPendenteTroca(null);
            a.setUltimaInvoiceUrl(null);
            if (p.vencimento() != null) {
                a.setProximoVencimento(pendente.getCiclo().fimDoCiclo(p.vencimento()));
            }
            tornarAtiva(a);
            return antiga != null && !antiga.equals(a.getAsaasSubscriptionId()) ? antiga : null;
        }

        switch (a.getStatus()) {
            case INADIMPLENTE -> {
                // Só regulariza quem paga a cobrança em atraso (ou uma mais nova), não uma confirmação antiga atrasada
                if (a.getAtrasadoDesde() == null || p.vencimento() == null || !p.vencimento().isBefore(a.getAtrasadoDesde())) {
                    tornarAtiva(a);
                }
            }
            case SUSPENSA -> {
                if (vencimentoSuspensao == null || (p.vencimento() != null && p.vencimento().isAfter(vencimentoSuspensao))) {
                    tornarAtiva(a);
                }
            }
            case CANCELAMENTO_AGENDADO, CANCELADA -> {
                // Assinatura já removida no Asaas: o valor pago estende o acesso, mas não volta a cobrar
                if (a.getCancelamentoAgendadoEm() == null) {
                    a.setCancelamentoAgendadoEm(relogio.agora());
                }
                a.setStatus(a.getAcessoPagoAte() != null && !hoje.isAfter(a.getAcessoPagoAte())
                        ? StatusAssinaturaEnum.CANCELAMENTO_AGENDADO : StatusAssinaturaEnum.CANCELADA);
            }
            default -> tornarAtiva(a);
        }
        return null;
    }

    private static void tornarAtiva(Assinatura a) {
        a.setStatus(StatusAssinaturaEnum.ATIVA);
        a.setAtrasadoDesde(null);
        a.setCancelamentoAgendadoEm(null);
    }

    private Resultado cobrancaVencida(Assinatura a, Pagamento p, boolean vigente, LocalDate hoje) {
        AsaasCobranca existente = cobrancaRepository.findByAsaasPaymentId(p.id()).orElse(null);
        if (existente != null && (existente.paga() || existente.revertida() || AsaasCobranca.DELETED.equals(existente.getStatus()))) {
            return new Resultado(AsaasWebhookEvento.IGNORADO_FORA_DE_ORDEM, a.getClinicaId());
        }
        if (vigente) {
            LocalDate venceu = p.vencimento() != null ? p.vencimento() : hoje;
            if (a.getStatus() == StatusAssinaturaEnum.ATIVA) {
                a.setStatus(StatusAssinaturaEnum.INADIMPLENTE);
                a.setAtrasadoDesde(venceu);
                a.setUltimaInvoiceUrl(p.invoiceUrl());
                salvar(a);
            } else if (a.getStatus() == StatusAssinaturaEnum.INADIMPLENTE
                    && (a.getAtrasadoDesde() == null || venceu.isBefore(a.getAtrasadoDesde()))) {
                a.setAtrasadoDesde(venceu);
                a.setUltimaInvoiceUrl(p.invoiceUrl());
                salvar(a);
            }
        }
        AsaasCobranca cobranca = cobranca(a.getClinicaId(), p, planoDa(a, vigente), cicloDa(a, vigente));
        cobranca.setStatus(AsaasCobranca.OVERDUE);
        cobrancaRepository.save(cobranca);
        return new Resultado(AsaasWebhookEvento.PROCESSADO, a.getClinicaId());
    }

    private Resultado pagamentoRevertido(Assinatura a, Pagamento p, boolean vigente, String evento, LocalDate hoje) {
        boolean estorno = PAYMENT_REFUNDED.equals(evento);
        if (p.id().equals(a.getUltimoAsaasPaymentId()) && a.getStatus() != StatusAssinaturaEnum.SUSPENSA) {
            // A cobrança que sustentava o período foi devolvida: o acesso pago termina ontem
            a.setStatus(StatusAssinaturaEnum.SUSPENSA);
            a.setAcessoPagoAte(hoje.minusDays(1));
            salvar(a);
        }
        if (!estorno) {
            log.warn("Chargeback solicitado na cobrança {} da clínica {}: conferir no painel do Asaas.", p.id(), a.getClinicaId());
        }
        AsaasCobranca cobranca = cobranca(a.getClinicaId(), p, planoDa(a, vigente), cicloDa(a, vigente));
        cobranca.setStatus(estorno ? AsaasCobranca.REFUNDED : AsaasCobranca.CHARGEBACK_REQUESTED);
        cobrancaRepository.save(cobranca);
        return new Resultado(AsaasWebhookEvento.PROCESSADO, a.getClinicaId());
    }

    private Resultado cobrancaRemovida(Assinatura a, Pagamento p, boolean vigente) {
        AsaasCobranca cobranca = cobranca(a.getClinicaId(), p, planoDa(a, vigente), cicloDa(a, vigente));
        if (cobranca.paga() || cobranca.revertida()) {
            return new Resultado(AsaasWebhookEvento.IGNORADO_FORA_DE_ORDEM, a.getClinicaId());
        }
        cobranca.setStatus(AsaasCobranca.DELETED);
        cobrancaRepository.save(cobranca);
        return new Resultado(AsaasWebhookEvento.PROCESSADO, a.getClinicaId());
    }

    private Resultado assinaturaEncerrada(Assinatura a, String subscriptionId, boolean vigente, LocalDate hoje) {
        if (vigente) {
            if (a.getStatus() != StatusAssinaturaEnum.CANCELAMENTO_AGENDADO && a.getStatus() != StatusAssinaturaEnum.CANCELADA) {
                AssinaturaService.encerrar(a, hoje, relogio);
                salvar(a);
            }
        } else if (subscriptionId.equals(a.getAssinaturaPendenteTroca().getAsaasSubscriptionId())) {
            a.setAssinaturaPendenteTroca(null);
            salvar(a);
        }
        return new Resultado(AsaasWebhookEvento.PROCESSADO, a.getClinicaId());
    }

    // ───────────── apoio ─────────────

    private static PlanoEnum planoDa(Assinatura a, boolean vigente) {
        return vigente ? a.getPlano() : a.getAssinaturaPendenteTroca().getPlano();
    }

    private static CicloAssinaturaEnum cicloDa(Assinatura a, boolean vigente) {
        CicloAssinaturaEnum ciclo = vigente ? a.getCiclo() : a.getAssinaturaPendenteTroca().getCiclo();
        return ciclo != null ? ciclo : CicloAssinaturaEnum.MENSAL;
    }

    /** Cobrança local (existente ou nova, ainda sem gravar) com os dados mais recentes do evento. */
    private AsaasCobranca cobranca(String clinicaId, Pagamento p, PlanoEnum plano, CicloAssinaturaEnum ciclo) {
        AsaasCobranca c = cobrancaRepository.findByAsaasPaymentId(p.id()).orElseGet(() -> AsaasCobranca.builder()
                .clinicaId(clinicaId)
                .asaasPaymentId(p.id())
                .asaasSubscriptionId(p.subscription())
                .plano(plano)
                .ciclo(ciclo)
                .createdAt(relogio.agora())
                .build());
        // A cobrança pode ter sido registrada antes de se saber de qual checkout ela era (webhook antes da resposta ao dono)
        if (c.getPlano() == null) c.setPlano(plano);
        if (c.getCiclo() == null) c.setCiclo(ciclo);
        if (p.valor() != null) c.setValor(p.valor());
        if (p.billingType() != null) c.setBillingType(p.billingType());
        if (p.vencimento() != null) c.setDueDate(p.vencimento());
        if (p.invoiceUrl() != null) c.setInvoiceUrl(p.invoiceUrl());
        if (p.bankSlipUrl() != null) c.setBankSlipUrl(p.bankSlipUrl());
        c.setUpdatedAt(relogio.agora());
        return c;
    }

    private void salvar(Assinatura a) {
        a.setUpdatedAt(relogio.agora());
        assinaturaRepository.save(a);
    }

    /** Fora da thread do webhook; se o Asaas não responder, tenta de novo e, por fim, avisa no log para remover à mão. */
    private void removerEmSegundoPlano(String subscriptionId, String clinicaId) {
        executor.execute(() -> {
            for (int i = 0; i < ESPERAS_REMOCAO_MS.length; i++) {
                try {
                    if (ESPERAS_REMOCAO_MS[i] > 0) {
                        Thread.sleep(ESPERAS_REMOCAO_MS[i]);
                    }
                    asaasClient.removerAssinatura(subscriptionId);
                    return;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (RuntimeException e) {
                    log.warn("Falha ao remover a assinatura antiga {} no Asaas (tentativa {}): {}", subscriptionId, i + 1, e.getMessage());
                }
            }
            log.error("Assinatura antiga {} da clínica {} continua ativa no Asaas e pode gerar nova cobrança: remover pelo painel.",
                    subscriptionId, clinicaId);
        });
    }

    private static String texto(JsonNode no, String campo) {
        return no != null && no.hasNonNull(campo) ? no.get(campo).asString() : null;
    }

    private static LocalDate data(JsonNode no, String campo) {
        String valor = texto(no, campo);
        if (valor == null || valor.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(valor.substring(0, 10));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
