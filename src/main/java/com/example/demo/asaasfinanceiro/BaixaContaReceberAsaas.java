package com.example.demo.asaasfinanceiro;

import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Recebimento;
import com.example.demo.service.RecebimentosContaReceber;
import com.example.demo.service.ComissaoApuracao;
import com.example.demo.service.VersaoFinanceiroService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Único ponto em que o Asaas mexe na conta a receber, e só nas contas que têm cobrança Asaas. As marcas
 * {@code asaasPagamentosBaixados}/{@code asaasPagamentosEstornados} fazem a mesma baixa ou o mesmo estorno nunca contar
 * duas vezes quando o Asaas reenvia o evento. Um pagamento está sempre em uma das duas, nunca nas duas: a disputa de
 * chargeback ganha refaz a baixa de um pagamento desfeito, e ele pode ser desfeito de novo depois. A baixa nunca soma
 * além do saldo: se a conta já foi recebida por fora (no todo ou em parte), o que sobra fica na cobrança como excedente,
 * com o alerta de duplicidade.
 */
@Component
public class BaixaContaReceberAsaas {

    private static final Logger log = LoggerFactory.getLogger(BaixaContaReceberAsaas.class);

    static final String BAIXADOS = "asaasPagamentosBaixados";
    static final String ESTORNADOS = "asaasPagamentosEstornados";
    static final String RESPONSAVEL = "Asaas";
    private static final int TENTATIVAS = 5;

    public enum Resultado {
        /** Somou o valor (até o saldo) e quitou, se cobriu. */
        BAIXADA,
        /** A conta já estava quitada, cancelada ou sem saldo: nada somado, a cobrança fica com o alerta. */
        DUPLICIDADE,
        /** A conta foi apagada no Bokka depois da cobrança. */
        SEM_CONTA
    }

    /** {@code aplicado}: quanto entrou na conta; {@code excedente}: o que não coube no saldo. */
    public record Baixa(Resultado resultado, BigDecimal aplicado, BigDecimal excedente) {
        static Baixa semConta() {
            return new Baixa(Resultado.SEM_CONTA, null, null);
        }
    }

    private final MongoTemplate mongoTemplate;
    private final RecebimentosContaReceber recebimentos;
    private final VersaoFinanceiroService versoes;
    private final ComissaoApuracao comissoes;

    public BaixaContaReceberAsaas(MongoTemplate mongoTemplate, RecebimentosContaReceber recebimentos,
                                  VersaoFinanceiroService versoes, ComissaoApuracao comissoes) {
        this.mongoTemplate = mongoTemplate;
        this.recebimentos = recebimentos;
        this.versoes = versoes;
        this.comissoes = comissoes;
    }

    /**
     * Aplica o pagamento confirmado no Asaas à cobrança local (sem gravar a cobrança) e dá a baixa na conta. Usado pelo
     * webhook e pela adoção de uma cobrança que já chegou paga, para a baixa nunca se perder.
     */
    public Resultado registrarPagamento(AsaasCobrancaPaciente c, AsaasClinicaClient.Cobranca p, boolean recebida, LocalDate dia) {
        BigDecimal valor = p.valor() != null ? p.valor() : c.getValor();
        Baixa b = valor == null ? Baixa.semConta()
                : baixar(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), valor, p.valorLiquido(), dia, forma(p, c),
                        credito(p, recebida), recebida);
        if (b.resultado() == Resultado.BAIXADA) {
            c.setValorBaixado(b.aplicado());
            if (b.excedente().signum() > 0) {
                c.setPagamentoEmDuplicidade(true);
                c.setValorExcedente(b.excedente());
                log.warn("Cobrança Asaas {} paga acima do saldo da conta a receber {} na clínica {}: excedente registrado.",
                        c.getAsaasPaymentId(), c.getContaReceberId(), c.getClinicaId());
            }
        } else if (b.resultado() == Resultado.DUPLICIDADE) {
            c.setPagamentoEmDuplicidade(true);
            c.setValorExcedente(valor);
            log.warn("Cobrança Asaas {} paga com a conta a receber {} já quitada ou cancelada na clínica {}.",
                    c.getAsaasPaymentId(), c.getContaReceberId(), c.getClinicaId());
        } else {
            log.warn("Cobrança Asaas {} paga, mas a conta a receber {} não existe mais na clínica {}.",
                    c.getAsaasPaymentId(), c.getContaReceberId(), c.getClinicaId());
        }
        c.mudarStatus(recebida ? StatusCobrancaAsaasEnum.RECEBIDA : StatusCobrancaAsaasEnum.CONFIRMADA);
        c.setPagoEm(dia);
        if (valor != null) c.setValor(valor);
        BigDecimal taxa = taxa(valor, p.valorLiquido());
        if (taxa != null) {
            c.setValorLiquido(p.valorLiquido());
            c.setTaxaAsaas(taxa);
        }
        c.setCreditoPrevistoEm(credito(p, recebida));
        registrarDevolucao(c, p);
        return b.resultado();
    }

    public Baixa baixar(String clinicaId, String contaId, String paymentId, BigDecimal valor, BigDecimal valorLiquido,
                        LocalDate pagoEm, FormaPagamentoEnum forma, LocalDate creditoPrevistoEm, boolean recebida) {
        for (int tentativa = 1; tentativa <= TENTATIVAS; tentativa++) {
            ContaReceber conta = mongoTemplate.findOne(daClinica(clinicaId, contaId), ContaReceber.class);
            if (conta == null) {
                return Baixa.semConta();
            }
            if (conta.getAsaasPagamentosBaixados() != null && conta.getAsaasPagamentosBaixados().contains(paymentId)) {
                Baixa b = jaBaixada(conta, paymentId, valor, pagoEm);
                completarTaxa(clinicaId, contaId, paymentId, valor, valorLiquido);
                if (creditoPrevistoEm != null || recebida) {
                    gravarCredito(clinicaId, contaId, paymentId, creditoPrevistoEm);
                }
                return b;
            }
            BigDecimal saldo = RecebimentosContaReceber.saldo(conta);
            if (RecebimentosContaReceber.encerrada(conta) || saldo.compareTo(RecebimentosContaReceber.CENTAVO) < 0) {
                return new Baixa(Resultado.DUPLICIDADE, BigDecimal.ZERO, valor);
            }
            BigDecimal aplicado = valor.min(saldo);
            BigDecimal taxa = taxa(valor, valorLiquido);
            Recebimento r = Recebimento.builder()
                    .id(UUID.randomUUID().toString())
                    .valor(aplicado.doubleValue())
                    .taxaAsaas(taxa == null ? null : taxa.doubleValue())
                    .valorLiquido(taxa == null ? null : liquido(aplicado, taxa).doubleValue())
                    .forma(forma)
                    .formaPrevista(conta.getFormaPagamento())
                    .data(pagoEm)
                    .creditoPrevistoEm(creditoPrevistoEm)
                    .origem(OrigemRecebimentoEnum.ASAAS)
                    .registradoPorNome(RESPONSAVEL)
                    .asaasPaymentId(paymentId)
                    .registradoEm(LocalDateTime.now())
                    .build();
            if (recebimentos.somar(conta, aplicado, r, pagoEm, Criteria.where(BAIXADOS).ne(paymentId),
                    new Update().addToSet(BAIXADOS, paymentId).pull(ESTORNADOS, paymentId))) {
                return new Baixa(Resultado.BAIXADA, aplicado, valor.subtract(aplicado));
            }
        }
        // A conta mudou a cada tentativa: o webhook tenta de novo (e, no limite, o Asaas reenvia o evento)
        throw new OptimisticLockingFailureException("Conta a receber " + contaId + " alterada durante a baixa do Asaas.");
    }

    /**
     * Reentrega de um pagamento que já entrou na conta: devolve o que foi somado da outra vez (o recebimento guarda), sem
     * somar de novo. Conta marcada antes do histórico de recebimentos: valia o valor inteiro.
     */
    private Baixa jaBaixada(ContaReceber conta, String paymentId, BigDecimal valor, LocalDate pagoEm) {
        BigDecimal aplicado = conta.getRecebimentos() == null ? valor : conta.getRecebimentos().stream()
                .filter(r -> paymentId.equals(r.getAsaasPaymentId()) && r.getEstornadoEm() == null && r.getValor() != null)
                .map(r -> RecebimentosContaReceber.dinheiro(r.getValor()))
                .findFirst().orElse(valor);
        // Marca gravada sem a quitação (baixa antiga em dois passos): quita agora
        if (conta.getStatus() != StatusFinanceiroEnum.PAGO && conta.getStatus() != StatusFinanceiroEnum.CANCELADO
                && RecebimentosContaReceber.saldo(conta).compareTo(RecebimentosContaReceber.CENTAVO) < 0) {
            mongoTemplate.updateFirst(daClinica(conta.getClinicaId(), conta.getId())
                            .addCriteria(Criteria.where("status").nin(StatusFinanceiroEnum.PAGO, StatusFinanceiroEnum.CANCELADO)),
                    new Update().set("status", StatusFinanceiroEnum.PAGO).set("dataPagamento", pagoEm)
                            .set("updatedAt", LocalDateTime.now()),
                    ContaReceber.class);
            versoes.mudou(conta.getClinicaId());
        }
        return new Baixa(Resultado.BAIXADA, aplicado, valor.subtract(aplicado).max(BigDecimal.ZERO));
    }

    /** Desfaz só o que este pagamento somou; a conta volta a PENDENTE se deixar de estar coberta. */
    public void estornar(String clinicaId, String contaId, String paymentId, BigDecimal valorBaixado) {
        mongoTemplate.updateFirst(daClinica(clinicaId, contaId).addCriteria(Criteria.where(ESTORNADOS).ne(paymentId)),
                new Update().inc("valorPago", -valorBaixado.doubleValue()).addToSet(ESTORNADOS, paymentId)
                        .pull(BAIXADOS, paymentId).set("updatedAt", LocalDateTime.now()),
                ContaReceber.class);
        // O recebimento fica no histórico, marcado como estornado (só o primeiro estorno marca)
        mongoTemplate.updateFirst(daClinica(clinicaId, contaId)
                        .addCriteria(Criteria.where("recebimentos").elemMatch(
                                Criteria.where("asaasPaymentId").is(paymentId).and("estornadoEm").is(null))),
                new Update().set("recebimentos.$.estornadoEm", LocalDateTime.now()).unset("recebimentos.$.creditoPrevistoEm"),
                ContaReceber.class);
        // Conta mexida à mão depois da baixa: o estorno nunca deixa o valor pago negativo
        mongoTemplate.updateFirst(daClinica(clinicaId, contaId).addCriteria(Criteria.where("valorPago").lt(0.0)),
                new Update().set("valorPago", 0.0), ContaReceber.class);
        ContaReceber atual = mongoTemplate.findOne(daClinica(clinicaId, contaId), ContaReceber.class);
        if (atual != null && atual.getStatus() == StatusFinanceiroEnum.PAGO && atual.getValorTotal() != null
                && RecebimentosContaReceber.saldo(atual).compareTo(RecebimentosContaReceber.CENTAVO) >= 0) {
            mongoTemplate.updateFirst(daClinica(clinicaId, contaId).addCriteria(Criteria.where("status").is(StatusFinanceiroEnum.PAGO)),
                    new Update().set("status", StatusFinanceiroEnum.PENDENTE).unset("dataPagamento")
                            .set("updatedAt", LocalDateTime.now()),
                    ContaReceber.class);
        }
        versoes.mudou(clinicaId);
        // Estorno ou chargeback de recebimento já fechado vira ajuste no próximo fechamento do dentista
        comissoes.conciliarContaSemFalhar(clinicaId, contaId);
    }

    /**
     * A taxa chegou depois da baixa (o Asaas mandou o valor líquido só num evento seguinte): completa a cobrança e o
     * recebimento que ainda estavam sem ela.
     */
    public void completarTaxa(AsaasCobrancaPaciente c, AsaasClinicaClient.Cobranca p) {
        BigDecimal valor = p.valor() != null ? p.valor() : c.getValor();
        BigDecimal taxa = taxa(valor, p.valorLiquido());
        if (taxa == null) {
            return;
        }
        // A taxa marca o "já preenchido": o líquido pode ter vindo antes, só como estimativa da cobrança em aberto
        if (c.getTaxaAsaas() == null) {
            c.setValorLiquido(p.valorLiquido());
            c.setTaxaAsaas(taxa);
        }
        if (c.getContaReceberId() != null) {
            completarTaxa(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), valor, p.valorLiquido());
        }
    }

    private void completarTaxa(String clinicaId, String contaId, String paymentId, BigDecimal valor, BigDecimal valorLiquido) {
        BigDecimal taxa = taxa(valor, valorLiquido);
        if (taxa == null) {
            return;
        }
        ContaReceber conta = mongoTemplate.findOne(daClinica(clinicaId, contaId), ContaReceber.class);
        Recebimento semTaxa = conta == null || conta.getRecebimentos() == null ? null : conta.getRecebimentos().stream()
                .filter(r -> paymentId.equals(r.getAsaasPaymentId()) && r.getEstornadoEm() == null
                        && r.getValorLiquido() == null && r.getValor() != null)
                .findFirst().orElse(null);
        if (semTaxa == null) {
            return;
        }
        BigDecimal liquido = liquido(RecebimentosContaReceber.dinheiro(semTaxa.getValor()), taxa);
        if (mongoTemplate.updateFirst(daClinica(clinicaId, contaId)
                        .addCriteria(Criteria.where("recebimentos").elemMatch(
                                Criteria.where("id").is(semTaxa.getId()).and("valorLiquido").is(null))),
                new Update().set("recebimentos.$.taxaAsaas", taxa.doubleValue())
                        .set("recebimentos.$.valorLiquido", liquido.doubleValue()),
                ContaReceber.class).getModifiedCount() > 0) {
            versoes.mudou(clinicaId);
            comissoes.conciliarContaSemFalhar(clinicaId, contaId);
        }
    }

    /**
     * Estorno parcial já concluído no Asaas: o que foi devolvido sai primeiro do excedente (dinheiro que nem era da conta)
     * e só o resto sai da conta, que volta a PENDENTE se deixar de estar coberta. O Asaas manda o total devolvido até
     * agora, então o mesmo estorno em outro evento não desconta de novo. Devolve true se a cobrança mudou.
     */
    public boolean registrarDevolucao(AsaasCobrancaPaciente c, AsaasClinicaClient.Cobranca p) {
        if (p.valorDevolvido() == null || c.getValor() == null || !c.getStatus().paga()) {
            return false;
        }
        BigDecimal total = p.valorDevolvido().min(c.getValor());
        BigDecimal novo = total.subtract(ouZero(c.getValorDevolvido()));
        if (novo.signum() <= 0) {
            return false;
        }
        BigDecimal excedente = ouZero(c.getValorExcedente());
        BigDecimal doExcedente = novo.min(excedente);
        BigDecimal daConta = novo.subtract(doExcedente);
        if (daConta.signum() > 0 && c.getValorBaixado() != null) {
            BigDecimal fica = c.getValorBaixado().subtract(daConta).max(BigDecimal.ZERO);
            reduzirRecebimento(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), fica);
            c.setValorBaixado(fica);
        }
        if (doExcedente.signum() > 0) {
            BigDecimal sobra = excedente.subtract(doExcedente);
            c.setValorExcedente(sobra.signum() > 0 ? sobra : null);
            c.setPagamentoEmDuplicidade(sobra.signum() > 0);
        }
        c.setValorDevolvido(total);
        return true;
    }

    /** Deixa o recebimento deste pagamento valendo {@code fica}. Já reduzido (evento retomado): não mexe. */
    private void reduzirRecebimento(String clinicaId, String contaId, String paymentId, BigDecimal fica) {
        for (int tentativa = 1; tentativa <= TENTATIVAS; tentativa++) {
            ContaReceber conta = mongoTemplate.findOne(daClinica(clinicaId, contaId), ContaReceber.class);
            Recebimento r = conta == null || conta.getRecebimentos() == null ? null : conta.getRecebimentos().stream()
                    .filter(x -> paymentId.equals(x.getAsaasPaymentId()) && x.getEstornadoEm() == null && x.getValor() != null)
                    .findFirst().orElse(null);
            BigDecimal sai = r == null ? BigDecimal.ZERO : RecebimentosContaReceber.dinheiro(r.getValor()).subtract(fica);
            if (sai.signum() <= 0) {
                return;
            }
            BigDecimal pago = RecebimentosContaReceber.dinheiro(conta.getValorPago()).subtract(sai).max(BigDecimal.ZERO);
            Update u = new Update().set("valorPago", pago.doubleValue())
                    .set("recebimentos.$.valor", fica.doubleValue())
                    .set("recebimentos.$.valorDevolvido", RecebimentosContaReceber.dinheiro(r.getValorDevolvido()).add(sai).doubleValue())
                    .set("updatedAt", LocalDateTime.now());
            if (r.getTaxaAsaas() != null) {
                // O Asaas não devolve a taxa no estorno
                u.set("recebimentos.$.valorLiquido", liquido(fica, RecebimentosContaReceber.dinheiro(r.getTaxaAsaas())).doubleValue());
            }
            if (conta.getStatus() == StatusFinanceiroEnum.PAGO && conta.getValorTotal() != null
                    && RecebimentosContaReceber.dinheiro(conta.getValorTotal()).subtract(pago)
                    .compareTo(RecebimentosContaReceber.CENTAVO) >= 0) {
                u.set("status", StatusFinanceiroEnum.PENDENTE).unset("dataPagamento");
            }
            if (mongoTemplate.updateFirst(RecebimentosContaReceber.comoFoiLida(conta).addCriteria(
                    Criteria.where("recebimentos").elemMatch(Criteria.where("id").is(r.getId())
                            .and("valor").is(r.getValor()).and("estornadoEm").is(null))), u, ContaReceber.class).getModifiedCount() > 0) {
                versoes.mudou(clinicaId);
                comissoes.conciliarContaSemFalhar(clinicaId, contaId);
                return;
            }
        }
        throw new OptimisticLockingFailureException("Conta a receber " + contaId + " alterada durante o estorno parcial do Asaas.");
    }

    /**
     * Quando o dinheiro de um pagamento já baixado cai: a previsão pode chegar ou mudar num evento seguinte, e deixa de
     * existir quando ele é recebido. Devolve true se a cobrança mudou.
     */
    public boolean atualizarCredito(AsaasCobrancaPaciente c, AsaasClinicaClient.Cobranca p) {
        boolean recebida = c.getStatus() == StatusCobrancaAsaasEnum.RECEBIDA;
        LocalDate credito = credito(p, recebida);
        if (credito == null && !recebida) {
            return false;
        }
        // Mesmo com a cobrança em dia: uma queda no meio da baixa pode ter deixado a previsão só no recebimento
        gravarCredito(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), credito);
        if (Objects.equals(credito, c.getCreditoPrevistoEm())) {
            return false;
        }
        c.setCreditoPrevistoEm(credito);
        return true;
    }

    private void gravarCredito(String clinicaId, String contaId, String paymentId, LocalDate credito) {
        Update u = credito == null ? new Update().unset("recebimentos.$.creditoPrevistoEm")
                : new Update().set("recebimentos.$.creditoPrevistoEm", credito);
        if (mongoTemplate.updateFirst(daClinica(clinicaId, contaId).addCriteria(Criteria.where("recebimentos").elemMatch(
                        Criteria.where("asaasPaymentId").is(paymentId).and("estornadoEm").is(null)
                                .and("creditoPrevistoEm").ne(credito))), u, ContaReceber.class).getModifiedCount() > 0) {
            versoes.mudou(clinicaId);
        }
    }

    /** Dia previsto do crédito, só para dinheiro que ainda não caiu. Na disputa ganha, a previsão antiga não vale mais. */
    private static LocalDate credito(AsaasClinicaClient.Cobranca p, boolean recebida) {
        return recebida || "AWAITING_CHARGEBACK_REVERSAL".equals(p.status()) ? null : p.creditoPrevistoEm();
    }

    private static BigDecimal ouZero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** valor - líquido do pagamento; null se o Asaas ainda não informou o líquido ou se ele não faz sentido. */
    static BigDecimal taxa(BigDecimal valor, BigDecimal valorLiquido) {
        if (valor == null || valorLiquido == null || valorLiquido.signum() < 0 || valorLiquido.compareTo(valor) > 0) {
            return null;
        }
        return valor.subtract(valorLiquido).setScale(2, RoundingMode.HALF_UP);
    }

    /** A taxa inteira sai do que entrou na conta, nunca abaixo de zero. */
    static BigDecimal liquido(BigDecimal aplicado, BigDecimal taxa) {
        return aplicado.subtract(taxa).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    /** A forma que o Asaas informa no pagamento; senão, o tipo da cobrança. Recebida em dinheiro no painel: DINHEIRO. */
    static FormaPagamentoEnum forma(AsaasClinicaClient.Cobranca p, AsaasCobrancaPaciente c) {
        if (p != null && "RECEIVED_IN_CASH".equals(p.status())) {
            return FormaPagamentoEnum.DINHEIRO;
        }
        if (p != null && p.billingType() != null) {
            switch (p.billingType()) {
                case "PIX": return FormaPagamentoEnum.PIX;
                case "BOLETO": return FormaPagamentoEnum.BOLETO;
                case "CREDIT_CARD": return FormaPagamentoEnum.CARTAO_CREDITO;
                case "DEBIT_CARD": return FormaPagamentoEnum.CARTAO_DEBITO;
                default: break;
            }
        }
        if (c.getTipo() == TipoCobrancaAsaasEnum.PIX) return FormaPagamentoEnum.PIX;
        if (c.getTipo() == TipoCobrancaAsaasEnum.BOLETO) return FormaPagamentoEnum.BOLETO;
        if (c.getTipo() == TipoCobrancaAsaasEnum.CREDIT_CARD) return FormaPagamentoEnum.CARTAO_CREDITO;
        return null;
    }

    private static Query daClinica(String clinicaId, String contaId) {
        return Query.query(Criteria.where("id").is(contaId).and("clinicaId").is(clinicaId));
    }
}
