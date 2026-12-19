package com.example.demo.config;

import com.example.demo.model.Agendamento;
import com.example.demo.model.ContaPagar;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.mongodb.MongoCommandException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Índices das consultas por período dos relatórios e do gráfico de produtividade. O projeto não liga a criação automática
 * de índices: criados na subida (idempotente). Os marcados com (*) têm o mesmo nome e a mesma chave de
 * {@code scripts/indices-dashboard.js}, para não existirem em dobro onde o script já rodou.
 */
@Component
public class RelatorioIndices {

    private static final Logger log = LoggerFactory.getLogger(RelatorioIndices.class);

    public record Indice(Class<?> colecao, String nome, List<String> campos) {}

    public static final List<Indice> INDICES = List.of(
            new Indice(ContaReceber.class, "contas_receber_clinica_recebimentos_data", List.of("clinicaId", "recebimentos.data")),
            // Estornos e contestações pelo dia em que aconteceram, e o valor a creditar no cartão: sem eles, as duas
            // consultas percorrem todas as contas da clínica (60 ms contra 1 a 2 ms com 50 mil contas)
            new Indice(ContaReceber.class, "contas_receber_clinica_recebimentos_estorno", List.of("clinicaId", "recebimentos.estornadoEm")),
            new Indice(ContaReceber.class, "contas_receber_clinica_recebimentos_credito",
                    List.of("clinicaId", "recebimentos.creditoPrevistoEm")),
            // (*) contas pagas antes do histórico de recebimentos
            new Indice(ContaReceber.class, "contas_receber_clinica_status_pagamento_paciente",
                    List.of("clinicaId", "status", "dataPagamento", "pacienteId", "valorPago")),
            // (*)
            new Indice(ContaReceber.class, "contas_receber_clinica_status_vencimento",
                    List.of("clinicaId", "status", "dataVencimento", "valorTotal", "valorPago")),
            new Indice(ContaPagar.class, "contas_pagar_clinica_status_pagamento", List.of("clinicaId", "status", "dataPagamento")),
            new Indice(ContaPagar.class, "contas_pagar_clinica_status_vencimento", List.of("clinicaId", "status", "dataVencimento")),
            // (*)
            new Indice(Agendamento.class, "agendamentos_clinica_data_status", List.of("clinicaId", "dataHoraInicio", "status")),
            // (*)
            new Indice(Agendamento.class, "agendamentos_clinica_dentista_data_status",
                    List.of("clinicaId", "dentistaId", "dataHoraInicio", "status")),
            // Fase 2: procedimentos (orçamentos por cadastro e concluídos por dataRealizacao) e novos pacientes
            new Indice(Procedimento.class, "procedimentos_clinica_criacao", List.of("clinicaId", "createdAt")),
            new Indice(Procedimento.class, "procedimentos_clinica_status_realizacao", List.of("clinicaId", "status", "dataRealizacao")),
            new Indice(Paciente.class, "pacientes_clinica_criacao", List.of("clinicaId", "createdAt")),
            // Fase 3: recebimentos e procedimentos de um dentista (comissão e faturamento por dentista)
            new Indice(ContaReceber.class, "contas_receber_clinica_dentista_recebimentos_data",
                    List.of("clinicaId", "dentistaId", "recebimentos.data")),
            new Indice(Procedimento.class, "procedimentos_clinica_dentista_status_realizacao",
                    List.of("clinicaId", "dentistaId", "status", "dataRealizacao")));

    private final MongoTemplate mongoTemplate;

    public RelatorioIndices(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void criar() {
        for (Indice indice : INDICES) {
            try {
                IndexOperations ops = mongoTemplate.indexOps(indice.colecao());
                if (ops.getIndexInfo().stream().anyMatch(existente -> atende(existente, indice.campos()))) {
                    continue;
                }
                Index novo = new Index().named(indice.nome());
                indice.campos().forEach(campo -> novo.on(campo, Sort.Direction.ASC));
                ops.createIndex(novo);
            } catch (RuntimeException e) {
                log.warn("Não foi possível criar o índice {}: {}", indice.nome(), motivo(e));
            }
        }
    }

    /** Código e nome do erro do Mongo (ex.: 86 IndexKeySpecsConflict). A mensagem fica de fora: pode citar dados. */
    private static String motivo(RuntimeException erro) {
        for (Throwable causa = erro; causa != null; causa = causa.getCause()) {
            if (causa instanceof MongoCommandException mongo) {
                return "erro " + mongo.getErrorCode() + " " + mongo.getErrorCodeName() + " do MongoDB";
            }
        }
        return erro.getClass().getSimpleName();
    }

    /** Um índice completo (sem filtro) que começa por estes campos já serve à consulta, qualquer que seja o nome. */
    private static boolean atende(IndexInfo existente, List<String> campos) {
        List<IndexField> chave = existente.getIndexFields();
        if (existente.isSparse() || existente.getPartialFilterExpression() != null || chave.size() < campos.size()) {
            return false;
        }
        for (int i = 0; i < campos.size(); i++) {
            if (!campos.get(i).equals(chave.get(i).getKey()) || chave.get(i).getDirection() != Sort.Direction.ASC) {
                return false;
            }
        }
        return true;
    }
}
