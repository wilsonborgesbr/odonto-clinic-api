package com.example.demo.config;

import com.example.demo.model.Conta;
import com.example.demo.model.User;
import com.mongodb.MongoCommandException;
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
 * Índices da conta única (docs/contrato-conta-unica.md): e-mail único entre as contas e no máximo um vínculo por conta
 * em cada clínica. Criados na subida (idempotente).
 */
@Component
public class ContaIndices {

    public static final String EMAIL_UNICO = "contas_email_unique";
    public static final String VINCULO_UNICO = "users_conta_clinica_unique";

    private static final Logger log = LoggerFactory.getLogger(ContaIndices.class);

    private final MongoTemplate mongoTemplate;

    public ContaIndices(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void criar() {
        criar(Conta.class, new Index().named(EMAIL_UNICO).on("email", Sort.Direction.ASC).unique());
        criar(User.class, new Index().named(VINCULO_UNICO).on("contaId", Sort.Direction.ASC).on("clinicaId", Sort.Direction.ASC)
                .unique().partial(PartialIndexFilter.of(Criteria.where("contaId").type(2))));
    }

    private void criar(Class<?> colecao, Index index) {
        try {
            mongoTemplate.indexOps(colecao).createIndex(index);
        } catch (RuntimeException e) {
            log.warn("Não foi possível criar um índice da conta única: {}", motivo(e));
        }
    }

    private static String motivo(RuntimeException erro) {
        for (Throwable causa = erro; causa != null; causa = causa.getCause()) {
            if (causa instanceof MongoCommandException mongo) {
                return "erro " + mongo.getErrorCode() + " " + mongo.getErrorCodeName() + " do MongoDB";
            }
        }
        return erro.getClass().getSimpleName();
    }
}
