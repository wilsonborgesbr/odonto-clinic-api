package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Cobranca;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasNotaFiscal;
import com.example.demo.model.AsaasFinanceiroWebhookEvento;
import com.example.demo.repository.AsaasCobrancaPacienteRepository;
import com.example.demo.repository.AsaasFinanceiroWebhookEventoRepository;
import com.example.demo.util.FusoBrasil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Set;

import static com.example.demo.model.AsaasFinanceiroWebhookEvento.ERRO;
import static com.example.demo.model.AsaasFinanceiroWebhookEvento.IGNORADO_COBRANCA_DESCONHECIDA;
import static com.example.demo.model.AsaasFinanceiroWebhookEvento.IGNORADO_EVENTO_NAO_TRATADO;
import static com.example.demo.model.AsaasFinanceiroWebhookEvento.IGNORADO_FORA_DE_ORDEM;
import static com.example.demo.model.AsaasFinanceiroWebhookEvento.PROCESSADO;
import static com.example.demo.model.AsaasFinanceiroWebhookEvento.PROCESSANDO;

/**
 * Eventos de cobrança da conta Asaas de cada clínica. Mesmo padrão do webhook da assinatura do Bokka, só que por
 * clínica: o índice único (clinicaId, eventId) barra a reentrega, e o estado da cobrança barra evento fora de ordem
 * (vencida depois de paga, confirmação depois do estorno). O Asaas entrega os eventos na ordem (webhook sequencial), e o
 * chargeback conta com isso: pagamento confirmado depois de uma contestação é a disputa ganha. Só mexe em cobranças que
 * o Bokka gerou; as criadas direto no painel do Asaas ficam registradas e ignoradas (a conciliação é outra fase).
 */
@Service
public class WebhookAsaasFinanceiroService {

    private static final Logger log = LoggerFactory.getLogger(WebhookAsaasFinanceiroService.class);

    static final String PAYMENT_CREATED = "PAYMENT_CREATED";
    static final String PAYMENT_UPDATED = "PAYMENT_UPDATED";
    static final String PAYMENT_CONFIRMED = "PAYMENT_CONFIRMED";
    static final String PAYMENT_RECEIVED = "PAYMENT_RECEIVED";
    static final String PAYMENT_OVERDUE = "PAYMENT_OVERDUE";
    static final String PAYMENT_REFUNDED = "PAYMENT_REFUNDED";
    static final String PAYMENT_DELETED = "PAYMENT_DELETED";
    static final String PAYMENT_PARTIALLY_REFUNDED = "PAYMENT_PARTIALLY_REFUNDED";
    static final String PAYMENT_REFUND_IN_PROGRESS = "PAYMENT_REFUND_IN_PROGRESS";
    static final String PAYMENT_CHARGEBACK_REQUESTED = "PAYMENT_CHARGEBACK_REQUESTED";
    static final String PAYMENT_CHARGEBACK_DISPUTE = "PAYMENT_CHARGEBACK_DISPUTE";
    static final String PAYMENT_AWAITING_CHARGEBACK_REVERSAL = "PAYMENT_AWAITING_CHARGEBACK_REVERSAL";
    /** Eventos que não movem dinheiro; todo o resto (pago, estornado, chargeback...) invalida o saldo guardado. */
    static final Set<String> SEM_EFEITO_NO_SALDO = Set.of(PAYMENT_CREATED, PAYMENT_UPDATED, PAYMENT_OVERDUE, PAYMENT_DELETED);

    /** Evento já registrado e concluído (reentrega): nada a fazer. */
    public static final String DUPLICADO = "DUPLICADO";
    /** Outra entrega do mesmo evento ainda está processando: o controller recusa para o Asaas reenviar depois. */
    public static final String EM_ANDAMENTO = "EM_ANDAMENTO";

    private static final int TENTATIVAS = 5;
    /** Acima do tempo que o Asaas espera a resposta e abaixo da primeira reentrega, como no webhook da assinatura. */
    static final Duration PROCESSANDO_ABANDONADO = Duration.ofSeconds(15);

    private enum Reivindicacao { PROCESSAR, CONCLUIDO, EM_ANDAMENTO }

    private final AsaasFinanceiroWebhookEventoRepository eventos;
    private final AsaasCobrancaPacienteRepository cobrancas;
    private final BaixaContaReceberAsaas baixa;
    private final MongoTemplate mongoTemplate;
    private final SaldoAsaasService saldoAsaas;
    private final CobrancaPacienteService cobrancaService;
    private final NotaFiscalAsaasService notaFiscalService;
    private Clock relogio = Clock.systemUTC();

    public WebhookAsaasFinanceiroService(AsaasFinanceiroWebhookEventoRepository eventos, AsaasCobrancaPacienteRepository cobrancas,
                                         BaixaContaReceberAsaas baixa, MongoTemplate mongoTemplate,
                                         SaldoAsaasService saldoAsaas, CobrancaPacienteService cobrancaService,
                                         NotaFiscalAsaasService notaFiscalService) {
        this.eventos = eventos;
        this.cobrancas = cobrancas;
        this.baixa = baixa;
        this.mongoTemplate = mongoTemplate;
        this.saldoAsaas = saldoAsaas;
        this.cobrancaService = cobrancaService;
        this.notaFiscalService = notaFiscalService;
    }

    void usarRelogio(Clock relogio) {
        this.relogio = relogio;
    }

    /**
     * Devolve o resultado gravado. Falha de banco sobe (o controller responde 500 e o Asaas reenvia); qualquer outro
     * erro fica registrado como ERRO e responde 200, para não travar a fila da clínica no Asaas.
     */
    public String receber(String clinicaId, String eventId, String evento, JsonNode payment) {
        boolean nota = evento != null && evento.startsWith("INVOICE_");
        String id = payment != null && payment.isObject() && payment.hasNonNull("id") ? payment.get("id").asString() : null;
        String paymentId = nota ? null : id;
        String invoiceId = nota ? id : null;
        Reivindicacao r = reivindicar(clinicaId, eventId, evento, paymentId, invoiceId);
        if (r == Reivindicacao.CONCLUIDO) {
            return DUPLICADO;
        }
        if (r == Reivindicacao.EM_ANDAMENTO) {
            return EM_ANDAMENTO;
        }
        try {
            String resultado = processar(clinicaId, evento, id == null ? null : payment);
            concluir(clinicaId, eventId, resultado, null);
            return resultado;
        } catch (DataAccessException e) {
            // Banco fora ou concorrência que não resolveu nas tentativas: 500, o Asaas reenvia e o evento é retomado
            marcarErroSemFalhar(clinicaId, eventId, "Falha temporária: " + e.getClass().getSimpleName());
            throw e;
        } catch (RuntimeException e) {
            log.error("Erro ao processar o evento {} ({}) do Asaas da clínica {}: {}", eventId, evento, clinicaId,
                    e.getClass().getSimpleName());
            marcarErroSemFalhar(clinicaId, eventId, e.getClass().getSimpleName());
            return ERRO;
        }
    }

    // ───────────── idempotência do evento ─────────────

    private Reivindicacao reivindicar(String clinicaId, String eventId, String evento, String paymentId, String invoiceId) {
        LocalDateTime agora = LocalDateTime.now();
        try {
            eventos.insert(AsaasFinanceiroWebhookEvento.builder()
                    .clinicaId(clinicaId).eventId(eventId).eventType(evento).asaasPaymentId(paymentId).asaasInvoiceId(invoiceId)
                    .resultado(PROCESSANDO).recebidoEm(agora).build());
            return Reivindicacao.PROCESSAR;
        } catch (DuplicateKeyException e) {
            Criteria retomavel = new Criteria().orOperator(
                    Criteria.where("resultado").is(ERRO),
                    Criteria.where("resultado").is(PROCESSANDO).and("recebidoEm").lt(agora.minus(PROCESSANDO_ABANDONADO)));
            Query query = Query.query(Criteria.where("clinicaId").is(clinicaId).and("eventId").is(eventId)).addCriteria(retomavel);
            Update update = new Update().set("resultado", PROCESSANDO).set("recebidoEm", agora).unset("erroDetalhe");
            if (mongoTemplate.findAndModify(query, update, AsaasFinanceiroWebhookEvento.class) != null) {
                return Reivindicacao.PROCESSAR;
            }
            boolean concluido = eventos.findByClinicaIdAndEventId(clinicaId, eventId)
                    .map(ev -> !PROCESSANDO.equals(ev.getResultado()) && !ERRO.equals(ev.getResultado()))
                    .orElse(false);
            return concluido ? Reivindicacao.CONCLUIDO : Reivindicacao.EM_ANDAMENTO;
        }
    }

    private void concluir(String clinicaId, String eventId, String resultado, String erro) {
        Update update = new Update().set("resultado", resultado);
        if (erro != null) {
            update.set("erroDetalhe", erro);
        }
        mongoTemplate.updateFirst(Query.query(Criteria.where("clinicaId").is(clinicaId).and("eventId").is(eventId)),
                update, AsaasFinanceiroWebhookEvento.class);
    }

    private void marcarErroSemFalhar(String clinicaId, String eventId, String detalhe) {
        try {
            concluir(clinicaId, eventId, ERRO, detalhe);
        } catch (RuntimeException e) {
            // banco fora: o registro fica PROCESSANDO e é retomado numa próxima entrega
        }
    }

    // ───────────── processamento ─────────────

    private String processar(String clinicaId, String evento, JsonNode payment) {
        if (payment != null && evento != null && evento.startsWith("INVOICE_")) {
            return comRetentativa(() -> notaFiscalService.webhook(clinicaId, evento, AsaasClinicaClient.notaFiscal(payment)));
        }
        if (payment == null || evento == null || !evento.startsWith("PAYMENT_")) {
            return IGNORADO_EVENTO_NAO_TRATADO;
        }
        if (!SEM_EFEITO_NO_SALDO.contains(evento)) {
            // Inclusive pagamento de cobrança criada no painel do Asaas: o saldo da conta mudou do mesmo jeito
            saldoAsaas.invalidar(clinicaId);
        }
        return comRetentativa(() -> aplicar(clinicaId, evento, payment));
    }

    private static String comRetentativa(java.util.function.Supplier<String> aplicar) {
        for (int tentativa = 1; ; tentativa++) {
            try {
                return aplicar.get();
            } catch (OptimisticLockingFailureException | DuplicateKeyException e) {
                if (tentativa >= TENTATIVAS) {
                    throw e;
                }
            }
        }
    }

    private String aplicar(String clinicaId, String evento, JsonNode payment) {
        Cobranca p = AsaasClinicaClient.cobranca(payment);
        AsaasCobrancaPaciente c = cobrancas.findByClinicaIdAndAsaasPaymentId(clinicaId, p.id())
                .orElseGet(() -> adotarReserva(clinicaId, p));
        if (c == null) {
            return IGNORADO_COBRANCA_DESCONHECIDA;
        }
        return switch (evento) {
            case PAYMENT_CREATED, PAYMENT_UPDATED -> atualizada(c, p);
            case PAYMENT_OVERDUE -> vencida(c);
            case PAYMENT_CONFIRMED, PAYMENT_RECEIVED -> paga(c, p, PAYMENT_RECEIVED.equals(evento), AsaasClinicaClient.dataPagamento(payment));
            // Disputa de chargeback ganha: pago de novo, com o dinheiro ainda a caminho (depois vem CONFIRMED ou RECEIVED)
            case PAYMENT_AWAITING_CHARGEBACK_REVERSAL -> paga(c, p, false, AsaasClinicaClient.dataPagamento(payment));
            case PAYMENT_CHARGEBACK_REQUESTED, PAYMENT_CHARGEBACK_DISPUTE -> contestada(c);
            case PAYMENT_PARTIALLY_REFUNDED -> devolvidaEmParte(c, p);
            // Ainda pode ser negado: a baixa só é desfeita no PAYMENT_REFUNDED
            case PAYMENT_REFUND_IN_PROGRESS -> PROCESSADO;
            case PAYMENT_REFUNDED -> estornada(c);
            case PAYMENT_DELETED -> removida(c);
            default -> IGNORADO_EVENTO_NAO_TRATADO;
        };
    }

    /**
     * Cobrança que o Bokka ainda não conhece, mas com a referência de uma conta que está com a reserva aberta: é a
     * criação que caiu sem resposta (ou que ainda está terminando). Adota para o pagamento não se perder.
     */
    private AsaasCobrancaPaciente adotarReserva(String clinicaId, Cobranca p) {
        if (p.externalReference() == null) {
            return null;
        }
        AsaasCobrancaPaciente reserva = cobrancas.findByClinicaIdAndContaReceberIdAndAbertaTrue(clinicaId, p.externalReference())
                .filter(r -> r.getStatus().interna())
                .orElse(null);
        if (reserva == null) {
            return null;
        }
        CobrancaPacienteService.preencher(reserva, p);
        // O status vem do evento abaixo: a adoção só liga a cobrança à reserva, sem aplicar o pagamento duas vezes
        reserva.mudarStatus(StatusCobrancaAsaasEnum.PENDENTE);
        reserva.setUpdatedAt(LocalDateTime.now());
        log.info("Cobrança Asaas {} adotada pela reserva da conta {} na clínica {}.", p.id(), p.externalReference(), clinicaId);
        return cobrancas.save(reserva);
    }

    private String atualizada(AsaasCobrancaPaciente c, Cobranca p) {
        if (!c.getStatus().aberta()) {
            return IGNORADO_FORA_DE_ORDEM;
        }
        if (p.valor() != null) c.setValor(p.valor());
        if (BaixaContaReceberAsaas.taxa(p.valor() != null ? p.valor() : c.getValor(), p.valorLiquido()) != null) {
            c.setValorLiquido(p.valorLiquido());
        }
        if (p.vencimento() != null) c.setVencimento(p.vencimento());
        if (p.invoiceUrl() != null) c.setInvoiceUrl(p.invoiceUrl());
        if (p.bankSlipUrl() != null) c.setBankSlipUrl(p.bankSlipUrl());
        salvar(c);
        return PROCESSADO;
    }

    private String vencida(AsaasCobrancaPaciente c) {
        if (c.getStatus() == StatusCobrancaAsaasEnum.VENCIDA) {
            return PROCESSADO;
        }
        if (c.getStatus() != StatusCobrancaAsaasEnum.PENDENTE) {
            return IGNORADO_FORA_DE_ORDEM;
        }
        c.mudarStatus(StatusCobrancaAsaasEnum.VENCIDA);
        salvar(c);
        return PROCESSADO;
    }

    private String paga(AsaasCobrancaPaciente c, Cobranca p, boolean recebida, LocalDate pagoEm) {
        if (c.getStatus() == StatusCobrancaAsaasEnum.ESTORNADA) {
            return IGNORADO_FORA_DE_ORDEM;
        }
        if (c.getStatus().paga()) {
            // A baixa já foi feita por esta cobrança: RECEIVED depois de CONFIRMED só atualiza o status e o que chegou
            // agora (taxa, previsão do crédito, estorno parcial)
            boolean semTaxa = c.getTaxaAsaas() == null;
            baixa.completarTaxa(c, p);
            boolean mudou = semTaxa && c.getTaxaAsaas() != null;
            if (recebida && c.getStatus() != StatusCobrancaAsaasEnum.RECEBIDA) {
                c.mudarStatus(StatusCobrancaAsaasEnum.RECEBIDA);
                mudou = true;
            }
            mudou |= baixa.atualizarCredito(c, p);
            mudou |= baixa.registrarDevolucao(c, p);
            if (mudou) {
                salvar(c);
            }
            return PROCESSADO;
        }
        boolean disputaGanha = c.getStatus() == StatusCobrancaAsaasEnum.CONTESTADA;
        LocalDate dia = pagoEm != null ? pagoEm : FusoBrasil.hoje(relogio);
        baixa.registrarPagamento(c, p, recebida, dia);
        salvar(c);
        if (disputaGanha) {
            log.info("Contestação da cobrança Asaas {} vencida pela clínica {}: baixa refeita.", c.getAsaasPaymentId(), c.getClinicaId());
            // Cobrança nova gerada durante a disputa: o paciente não pode pagar a mesma conta duas vezes
            cobrancaService.cancelarAbertaDaConta(c.getClinicaId(), c.getContaReceberId());
        }
        return PROCESSADO;
    }

    /**
     * Chargeback: o paciente contestou a compra no cartão e o Asaas segura o dinheiro. A baixa é desfeita agora; perder a
     * disputa traz PAYMENT_REFUNDED, ganhar traz a confirmação de novo.
     */
    private String contestada(AsaasCobrancaPaciente c) {
        if (c.getStatus() == StatusCobrancaAsaasEnum.CONTESTADA) {
            return PROCESSADO;
        }
        if (c.getStatus() == StatusCobrancaAsaasEnum.ESTORNADA) {
            return IGNORADO_FORA_DE_ORDEM;
        }
        boolean tirouValor = c.getValorBaixado() != null && c.getValorBaixado().signum() > 0;
        if (c.getValorBaixado() != null) {
            baixa.estornar(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), c.getValorBaixado());
        }
        // Nada deste pagamento vale mais, nem o que havia a devolver; se a clínica ganhar, a baixa refaz tudo do zero
        c.setValorBaixado(null);
        c.setValorExcedente(null);
        c.setPagamentoEmDuplicidade(null);
        c.setValorDevolvido(null);
        c.setCreditoPrevistoEm(null);
        c.mudarStatus(StatusCobrancaAsaasEnum.CONTESTADA);
        salvar(c);
        notaFiscalService.alertarPagamentoDesfeito(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), tirouValor,
                AsaasNotaFiscal.Alerta.CHARGEBACK);
        log.warn("Cobrança Asaas {} contestada no cartão (chargeback) na clínica {}.", c.getAsaasPaymentId(), c.getClinicaId());
        return PROCESSADO;
    }

    private String devolvidaEmParte(AsaasCobrancaPaciente c, Cobranca p) {
        if (!c.getStatus().paga()) {
            return IGNORADO_FORA_DE_ORDEM;
        }
        if (p.valorDevolvido() == null) {
            log.warn("Estorno parcial da cobrança Asaas {} na clínica {} sem nenhum estorno concluído no evento.",
                    c.getAsaasPaymentId(), c.getClinicaId());
        }
        if (baixa.registrarDevolucao(c, p)) {
            salvar(c);
        }
        return PROCESSADO;
    }

    private String estornada(AsaasCobrancaPaciente c) {
        if (c.getStatus() == StatusCobrancaAsaasEnum.ESTORNADA) {
            return PROCESSADO;
        }
        boolean tirouValor = c.getValorBaixado() != null && c.getValorBaixado().signum() > 0;
        if (c.getValorBaixado() != null) {
            baixa.estornar(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), c.getValorBaixado());
        }
        // Tudo voltou ao paciente, inclusive o excedente: não sobra nada a devolver
        c.setValorBaixado(null);
        c.setValorExcedente(null);
        c.setPagamentoEmDuplicidade(null);
        c.setCreditoPrevistoEm(null);
        c.mudarStatus(StatusCobrancaAsaasEnum.ESTORNADA);
        salvar(c);
        notaFiscalService.alertarPagamentoDesfeito(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), tirouValor,
                AsaasNotaFiscal.Alerta.ESTORNO);
        return PROCESSADO;
    }

    private String removida(AsaasCobrancaPaciente c) {
        if (c.getStatus() == StatusCobrancaAsaasEnum.REMOVIDA) {
            return PROCESSADO;
        }
        if (!c.getStatus().aberta()) {
            return IGNORADO_FORA_DE_ORDEM;
        }
        c.mudarStatus(StatusCobrancaAsaasEnum.REMOVIDA);
        salvar(c);
        return PROCESSADO;
    }

    private void salvar(AsaasCobrancaPaciente c) {
        c.setUpdatedAt(LocalDateTime.now());
        cobrancas.save(c);
    }
}
