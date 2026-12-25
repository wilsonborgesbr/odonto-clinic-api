package com.example.demo.config;

import com.example.demo.model.Orcamento;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import java.util.List;

/** Índices dos orçamentos, criados na subida (idempotente). O único garante um só rascunho por versão. */
@Component
public class OrcamentoIndices {

    public static final String VERSAO_UNICA = "orcamentos_clinica_numero_versao_unique";

    private static final Logger log = LoggerFactory.getLogger(OrcamentoIndices.class);

    private final MongoTemplate mongoTemplate;

    public OrcamentoIndices(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void criar() {
        criar(indice(VERSAO_UNICA, "clinicaId", "numero", "versao").unique());
        criar(indice("orcamentos_clinica_paciente_criacao", "clinicaId", "pacienteId", "createdAt"));
        criar(indice("orcamentos_clinica_envio", "clinicaId", "enviadoEm"));
    }

    private static Index indice(String nome, String... campos) {
        Index index = new Index().named(nome);
        List.of(campos).forEach(campo -> index.on(campo, Sort.Direction.ASC));
        return index;
    }

    private void criar(Index index) {
        try {
            mongoTemplate.indexOps(Orcamento.class).createIndex(index);
        } catch (RuntimeException e) {
            log.warn("Não foi possível criar um índice de orçamentos: {}", e.getClass().getSimpleName());
        }
    }
}
