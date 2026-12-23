package com.example.demo.config;

import com.example.demo.model.Clinica;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Índice único do código da clínica, criado na subida (o auto-index do Spring Data está desligado). É ele que garante a
 * unicidade do código gerado no cadastro (docs/contrato-conta-unica.md, seção 6). Com códigos repetidos no banco o
 * índice não pode ser criado: a aplicação sobe assim mesmo e o log aponta os códigos a corrigir.
 */
@Component
public class ClinicaIndices {

    /** Mesmo nome que o Spring dá ao {@code @Indexed} do campo: não conflita com um índice criado por ele. */
    public static final String CODIGO_UNICO = "codigo";
    static final int MAX_CODIGOS_NO_LOG = 20;

    private static final Logger log = LoggerFactory.getLogger(ClinicaIndices.class);

    private final MongoTemplate mongoTemplate;

    public ClinicaIndices(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void aoSubir() {
        criarIndiceDoCodigo();
    }

    /** @return true se o índice único existe ao final (já existia ou foi criado). */
    public boolean criarIndiceDoCodigo() {
        try {
            if (jaExiste()) {
                return true;
            }
            List<String> repetidos = codigosRepetidos();
            if (!repetidos.isEmpty()) {
                log.error("Índice único de clinicas.codigo NÃO criado: há códigos repetidos ({} no total, até {} listados): {}. "
                                + "Corrija os códigos e reinicie a aplicação.", repetidos.size(), MAX_CODIGOS_NO_LOG,
                        repetidos.subList(0, Math.min(repetidos.size(), MAX_CODIGOS_NO_LOG)));
                return false;
            }
            mongoTemplate.indexOps(Clinica.class).createIndex(new Index().named(CODIGO_UNICO).on("codigo", Sort.Direction.ASC).unique());
            return true;
        } catch (RuntimeException e) {
            log.error("Não foi possível criar o índice único de clinicas.codigo: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean jaExiste() {
        return mongoTemplate.indexOps(Clinica.class).getIndexInfo().stream()
                .anyMatch(i -> i.isUnique() && i.getIndexFields().size() == 1 && "codigo".equals(i.getIndexFields().get(0).getKey()));
    }

    List<String> codigosRepetidos() {
        Aggregation agregacao = Aggregation.newAggregation(
                Aggregation.group("codigo").count().as("total"),
                Aggregation.match(Criteria.where("total").gt(1)),
                Aggregation.sort(Sort.Direction.ASC, "_id"));
        return mongoTemplate.aggregate(agregacao, Clinica.class, Document.class).getMappedResults().stream()
                .map(d -> String.valueOf(d.get("_id")))
                .toList();
    }
}
