package com.example.demo.service;

import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Recebimento;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Único jeito de somar um valor recebido numa conta a receber, para a baixa manual e a do Asaas. A soma só vale se a conta
 * ainda estiver como foi lida (status, total e valor pago): nenhuma das duas sobrescreve a outra, e o saldo conferido
 * antes de somar continua sendo o saldo na hora da gravação.
 */
@Component
public class RecebimentosContaReceber {

    public static final BigDecimal CENTAVO = new BigDecimal("0.005");

    private final MongoTemplate mongoTemplate;
    private final VersaoFinanceiroService versoes;

    public RecebimentosContaReceber(MongoTemplate mongoTemplate, VersaoFinanceiroService versoes) {
        this.mongoTemplate = mongoTemplate;
        this.versoes = versoes;
    }

    /** Total menos o já pago, em 2 casas (pode ser negativo em conta paga a mais antes desta regra). */
    public static BigDecimal saldo(ContaReceber conta) {
        return dinheiro(conta.getValorTotal()).subtract(dinheiro(conta.getValorPago()));
    }

    public static BigDecimal dinheiro(Double valor) {
        return BigDecimal.valueOf(valor == null ? 0.0 : valor).setScale(2, RoundingMode.HALF_UP);
    }

    public static boolean encerrada(ContaReceber conta) {
        return conta.getStatus() == StatusFinanceiroEnum.PAGO || conta.getStatus() == StatusFinanceiroEnum.CANCELADO;
    }

    /**
     * Soma {@code valor} à conta lida, guarda o recebimento e quita a conta (com {@code dataQuitacao}) se o total ficar
     * coberto. {@code condicao} e {@code update} levam o que o chamador precisar a mais na mesma gravação. Devolve false se
     * a conta mudou desde a leitura: o chamador relê e decide de novo.
     */
    public boolean somar(ContaReceber lida, BigDecimal valor, Recebimento recebimento, LocalDate dataQuitacao,
                         Criteria condicao, Update update) {
        Query query = comoFoiLida(lida);
        if (condicao != null) {
            query.addCriteria(condicao);
        }
        BigDecimal novoPago = dinheiro(lida.getValorPago()).add(valor).setScale(2, RoundingMode.HALF_UP);
        Update u = update != null ? update : new Update();
        u.set("valorPago", novoPago.doubleValue())
                .push("recebimentos", recebimento)
                .set("updatedAt", LocalDateTime.now());
        if (lida.getValorTotal() != null && novoPago.compareTo(dinheiro(lida.getValorTotal()).subtract(CENTAVO)) >= 0) {
            u.set("status", StatusFinanceiroEnum.PAGO).set("dataPagamento", dataQuitacao);
        }
        boolean somou = mongoTemplate.updateFirst(query, u, ContaReceber.class).getModifiedCount() > 0;
        if (somou) {
            versoes.mudou(lida.getClinicaId());
        }
        return somou;
    }

    /** Quita a conta lida sem somar recebimento (glosa total do lote do convênio). False se a conta mudou desde a leitura. */
    public boolean quitar(ContaReceber lida, Criteria condicao, Update update) {
        Query query = comoFoiLida(lida);
        if (condicao != null) {
            query.addCriteria(condicao);
        }
        boolean quitou = mongoTemplate.updateFirst(query, update.set("updatedAt", LocalDateTime.now()), ContaReceber.class).getModifiedCount() > 0;
        if (quitou) {
            versoes.mudou(lida.getClinicaId());
        }
        return quitou;
    }

    /** A conta exatamente como foi lida nos campos que decidem a soma. */
    public static Query comoFoiLida(ContaReceber lida) {
        return Query.query(Criteria.where("id").is(lida.getId())
                .and("clinicaId").is(lida.getClinicaId())
                .and("status").is(lida.getStatus())
                .and("valorTotal").is(lida.getValorTotal())
                .and("valorPago").is(lida.getValorPago()));
    }
}
