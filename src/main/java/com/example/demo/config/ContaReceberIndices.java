package com.example.demo.config;

import com.example.demo.model.ContaReceber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

/**
 * Índice único das parcelas geradas a partir de um procedimento: (clinicaId, geradaDoProcedimentoId, parcelaAtual).
 * Parcial: só vale para as contas da geração automática. Contas criadas à mão e as antigas não têm o campo e ficam de
 * fora, então o fluxo manual não muda. O projeto não liga a criação automática de índices: criado na subida (idempotente).
 */
@Component
public class ContaReceberIndices {

    public static final String PARCELA_GERADA_UNIQUE = "clinica_procedimento_parcela_gerada_unique";

    private static final Logger log = LoggerFactory.getLogger(ContaReceberIndices.class);

    private final MongoTemplate mongoTemplate;

    public ContaReceberIndices(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public static final String DO_ORCAMENTO = "contas_clinica_orcamento";

    @EventListener(ApplicationReadyEvent.class)
    public void criar() {
        try {
            mongoTemplate.indexOps(ContaReceber.class).createIndex(new Index()
                    .on("clinicaId", Sort.Direction.ASC).on("orcamentoId", Sort.Direction.ASC).named(DO_ORCAMENTO));
        } catch (RuntimeException e) {
            log.warn("Não foi possível criar o índice {} de contas a receber: {}", DO_ORCAMENTO, e.getClass().getSimpleName());
        }
        try {
            mongoTemplate.indexOps(ContaReceber.class).createIndex(new Index()
                    .on("clinicaId", Sort.Direction.ASC)
                    .on("geradaDoProcedimentoId", Sort.Direction.ASC)
                    .on("parcelaAtual", Sort.Direction.ASC)
                    .unique()
                    .partial(PartialIndexFilter.of(Criteria.where("geradaDoProcedimentoId").type(2)))
                    .named(PARCELA_GERADA_UNIQUE));
        } catch (RuntimeException e) {
            log.warn("Não foi possível criar o índice {} de contas a receber: {}", PARCELA_GERADA_UNIQUE, e.getClass().getSimpleName());
        }
    }
}
