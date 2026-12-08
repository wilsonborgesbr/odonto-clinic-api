package com.example.demo.asaasfinanceiro;

import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.ContaReceber;
import com.mongodb.client.result.UpdateResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Único ponto em que o Asaas mexe na conta a receber, e só nas contas que têm cobrança Asaas: o fluxo manual não
 * muda. As marcas {@code asaasPagamentosBaixados}/{@code asaasPagamentosEstornados} (fora do modelo Java, só nessas
 * contas) fazem a mesma baixa ou o mesmo estorno nunca contar duas vezes quando o Asaas reenvia o evento.
 */
@Component
public class BaixaContaReceberAsaas {

    private static final Logger log = LoggerFactory.getLogger(BaixaContaReceberAsaas.class);

    static final String BAIXADOS = "asaasPagamentosBaixados";
    static final String ESTORNADOS = "asaasPagamentosEstornados";
    private static final double CENTAVO = 0.005;

    public enum Resultado {
        /** Somou o valor (e quitou, se cobriu o saldo). */
        BAIXADA,
        /** A conta já estava quitada ou cancelada por outro meio: nada somado, a cobrança fica com o alerta. */
        DUPLICIDADE,
        /** A conta foi apagada no Bokka depois da cobrança. */
        SEM_CONTA
    }

    private final MongoTemplate mongoTemplate;

    public BaixaContaReceberAsaas(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /**
     * Aplica o pagamento confirmado no Asaas à cobrança local (sem gravar a cobrança) e dá a baixa na conta: soma o
     * valor, ou marca duplicidade se a conta já estava quitada por outro meio. Usado pelo webhook e pela adoção de uma
     * cobrança que já chegou paga, para a baixa nunca se perder.
     */
    public Resultado registrarPagamento(AsaasCobrancaPaciente c, AsaasClinicaClient.Cobranca p, boolean recebida, LocalDate dia) {
        BigDecimal valor = p.valor() != null ? p.valor() : c.getValor();
        Resultado r = valor == null ? Resultado.SEM_CONTA
                : baixar(c.getClinicaId(), c.getContaReceberId(), c.getAsaasPaymentId(), valor, dia);
        if (r == Resultado.BAIXADA) {
            c.setValorBaixado(valor);
        } else if (r == Resultado.DUPLICIDADE) {
            c.setPagamentoEmDuplicidade(true);
            log.warn("Cobrança Asaas {} paga com a conta a receber {} já quitada ou cancelada na clínica {}.",
                    c.getAsaasPaymentId(), c.getContaReceberId(), c.getClinicaId());
        } else {
            log.warn("Cobrança Asaas {} paga, mas a conta a receber {} não existe mais na clínica {}.",
                    c.getAsaasPaymentId(), c.getContaReceberId(), c.getClinicaId());
        }
        c.mudarStatus(recebida ? StatusCobrancaAsaasEnum.RECEBIDA : StatusCobrancaAsaasEnum.CONFIRMADA);
        c.setPagoEm(dia);
        if (valor != null) c.setValor(valor);
        if (p.valorLiquido() != null) {
            c.setValorLiquido(p.valorLiquido());
            if (valor != null) c.setTaxaAsaas(valor.subtract(p.valorLiquido()));
        }
        return r;
    }

    public Resultado baixar(String clinicaId, String contaId, String paymentId, BigDecimal valor, LocalDate pagoEm) {
        ContaReceber conta = mongoTemplate.findOne(daClinica(clinicaId, contaId), ContaReceber.class);
        if (conta == null) {
            return Resultado.SEM_CONTA;
        }
        if (!jaMarcada(clinicaId, contaId, BAIXADOS, paymentId)) {
            if (quitadaOuCancelada(conta)) {
                return Resultado.DUPLICIDADE;
            }
            if (conta.getValorPago() == null) {
                mongoTemplate.updateFirst(daClinica(clinicaId, contaId).addCriteria(Criteria.where("valorPago").is(null)),
                        new Update().set("valorPago", 0.0), ContaReceber.class);
            }
            UpdateResult r = mongoTemplate.updateFirst(daClinica(clinicaId, contaId)
                            .addCriteria(Criteria.where("status").nin(List.of(StatusFinanceiroEnum.PAGO, StatusFinanceiroEnum.CANCELADO)))
                            .addCriteria(Criteria.where(BAIXADOS).ne(paymentId)),
                    new Update().inc("valorPago", valor.doubleValue()).addToSet(BAIXADOS, paymentId)
                            .set("updatedAt", LocalDateTime.now()),
                    ContaReceber.class);
            if (r.getModifiedCount() == 0 && !jaMarcada(clinicaId, contaId, BAIXADOS, paymentId)) {
                return Resultado.DUPLICIDADE;
            }
        }
        // Separado da soma para valer também na reentrega que chega depois de uma soma sem a quitação
        ContaReceber atual = mongoTemplate.findOne(daClinica(clinicaId, contaId), ContaReceber.class);
        if (atual != null && atual.getStatus() != StatusFinanceiroEnum.PAGO && atual.getValorTotal() != null
                && atual.getValorPago() != null && atual.getValorPago() >= atual.getValorTotal() - CENTAVO) {
            mongoTemplate.updateFirst(daClinica(clinicaId, contaId)
                            .addCriteria(Criteria.where("status").ne(StatusFinanceiroEnum.PAGO)),
                    new Update().set("status", StatusFinanceiroEnum.PAGO).set("dataPagamento", pagoEm)
                            .set("updatedAt", LocalDateTime.now()),
                    ContaReceber.class);
        }
        return Resultado.BAIXADA;
    }

    /** Desfaz só o que este pagamento somou; a conta volta a PENDENTE se deixar de estar coberta. */
    public void estornar(String clinicaId, String contaId, String paymentId, BigDecimal valorBaixado) {
        mongoTemplate.updateFirst(daClinica(clinicaId, contaId).addCriteria(Criteria.where(ESTORNADOS).ne(paymentId)),
                new Update().inc("valorPago", -valorBaixado.doubleValue()).addToSet(ESTORNADOS, paymentId)
                        .pull(BAIXADOS, paymentId).set("updatedAt", LocalDateTime.now()),
                ContaReceber.class);
        // Conta mexida à mão depois da baixa: o estorno nunca deixa o valor pago negativo
        mongoTemplate.updateFirst(daClinica(clinicaId, contaId).addCriteria(Criteria.where("valorPago").lt(0.0)),
                new Update().set("valorPago", 0.0), ContaReceber.class);
        ContaReceber atual = mongoTemplate.findOne(daClinica(clinicaId, contaId), ContaReceber.class);
        if (atual != null && atual.getStatus() == StatusFinanceiroEnum.PAGO && atual.getValorTotal() != null
                && atual.getValorPago() != null && atual.getValorPago() < atual.getValorTotal() - CENTAVO) {
            mongoTemplate.updateFirst(daClinica(clinicaId, contaId).addCriteria(Criteria.where("status").is(StatusFinanceiroEnum.PAGO)),
                    new Update().set("status", StatusFinanceiroEnum.PENDENTE).unset("dataPagamento")
                            .set("updatedAt", LocalDateTime.now()),
                    ContaReceber.class);
        }
    }

    private boolean jaMarcada(String clinicaId, String contaId, String marca, String paymentId) {
        return mongoTemplate.exists(daClinica(clinicaId, contaId).addCriteria(Criteria.where(marca).is(paymentId)),
                ContaReceber.class);
    }

    private static boolean quitadaOuCancelada(ContaReceber conta) {
        return conta.getStatus() == StatusFinanceiroEnum.PAGO || conta.getStatus() == StatusFinanceiroEnum.CANCELADO;
    }

    private static Query daClinica(String clinicaId, String contaId) {
        return Query.query(Criteria.where("id").is(contaId).and("clinicaId").is(clinicaId));
    }
}
