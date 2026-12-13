package com.example.demo.asaasfinanceiro;

import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasConfiguracaoFiscal;
import com.example.demo.model.AsaasNotaFiscal;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.AsaasFinanceiroWebhookEvento;
import com.example.demo.model.AsaasPacienteVinculo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * O projeto não liga a criação automática de índices. Aqui os índices do financeiro Asaas são criados na subida
 * (idempotente): os únicos impedem duas conexões da mesma clínica, duas cobranças abertas na mesma conta a receber,
 * o reprocessamento de um evento do webhook, duas configurações fiscais da mesma clínica e duas notas fiscais valendo
 * para a mesma conta.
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
        for (Class<?> entidade : List.of(AsaasFinanceiroConexao.class, AsaasPacienteVinculo.class,
                AsaasCobrancaPaciente.class, AsaasFinanceiroWebhookEvento.class, AsaasConfiguracaoFiscal.class,
                AsaasNotaFiscal.class)) {
            try {
                IndexOperations ops = mongoTemplate.indexOps(entidade);
                var resolver = new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext());
                for (IndexDefinition indice : resolver.resolveIndexFor(entidade)) {
                    ops.createIndex(indice);
                }
            } catch (RuntimeException e) {
                log.warn("Não foi possível criar os índices de {}: {}", entidade.getSimpleName(), e.getClass().getSimpleName());
            }
        }
    }
}
