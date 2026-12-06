package com.example.demo.asaasfinanceiro;

import com.example.demo.model.AsaasFinanceiroConexao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.stereotype.Component;

/**
 * O projeto não liga a criação automática de índices. Aqui o índice único por clínica é criado na subida
 * (idempotente): é ele que impede duas conexões da mesma clínica.
 */
@Component
public class AsaasFinanceiroIndices {

    private static final Logger log = LoggerFactory.getLogger(AsaasFinanceiroIndices.class);

    private final MongoTemplate mongoTemplate;

    public AsaasFinanceiroIndices(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void criar() {
        try {
            IndexOperations ops = mongoTemplate.indexOps(AsaasFinanceiroConexao.class);
            var resolver = new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext());
            for (IndexDefinition indice : resolver.resolveIndexFor(AsaasFinanceiroConexao.class)) {
                ops.createIndex(indice);
            }
        } catch (RuntimeException e) {
            log.warn("Não foi possível criar os índices de AsaasFinanceiroConexao: {}", e.getClass().getSimpleName());
        }
    }
}
