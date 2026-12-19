package com.example.demo.config;

import com.example.demo.model.AjusteComissao;
import com.example.demo.model.FechamentoComissao;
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

import java.util.List;

/**
 * Índices das comissões (docs/contrato-modulo-relatorios.md, seção 23). Os únicos são a trava de idempotência: um item
 * (ou um ajuste) só pode estar em um fechamento ativo, e um ajuste não nasce duas vezes. Criados na subida (idempotente).
 */
@Component
public class ComissaoIndices {

    public static final String ITEM_UNICO = "fechamentos_comissao_item_ativo_unique";
    public static final String AJUSTE_INCLUIDO_UNICO = "fechamentos_comissao_ajuste_ativo_unique";
    public static final String AJUSTE_UNICO = "ajustes_comissao_chave_unique";
    public static final String DIARIA_UNICA = "diarias_dentista_dentista_data_unique";

    private static final Logger log = LoggerFactory.getLogger(ComissaoIndices.class);

    private final MongoTemplate mongoTemplate;

    public ComissaoIndices(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void criar() {
        criar(FechamentoComissao.class, indice(ITEM_UNICO, "clinicaId", "itens.chave").unique()
                .partial(PartialIndexFilter.of(Criteria.where("travaItens").is(true))));
        criar(FechamentoComissao.class, indice(AJUSTE_INCLUIDO_UNICO, "clinicaId", "ajustes.chave").unique()
                .partial(PartialIndexFilter.of(Criteria.where("travaAjustes").is(true))));
        criar(FechamentoComissao.class, indice("fechamentos_comissao_clinica_conta", "clinicaId", "itens.contaReceberId"));
        criar(FechamentoComissao.class, indice("fechamentos_comissao_clinica_procedimento", "clinicaId", "itens.procedimentoId"));
        criar(FechamentoComissao.class, indice("fechamentos_comissao_clinica_dentista_fechamento", "clinicaId", "dentistaId", "fechadoEm"));
        criar(FechamentoComissao.class, indice("fechamentos_comissao_clinica_item_data", "clinicaId", "itens.data"));
        criar(AjusteComissao.class, indice(AJUSTE_UNICO, "clinicaId", "chave").unique());
        criar(AjusteComissao.class, indice("ajustes_comissao_clinica_item", "clinicaId", "itemChave"));
        criar(AjusteComissao.class, indice("ajustes_comissao_clinica_dentista_fechamento", "clinicaId", "dentistaId", "fechamentoId"));
        criar(AjusteComissao.class, indice("ajustes_comissao_clinica_origem", "clinicaId", "fechamentoOrigemId"));
        criar(com.example.demo.model.DiariaDentista.class, indice(DIARIA_UNICA, "clinicaId", "dentistaId", "data").unique());
        criar(com.example.demo.model.DiariaDentista.class, indice("diarias_dentista_clinica_data", "clinicaId", "data"));
    }

    private static Index indice(String nome, String... campos) {
        Index index = new Index().named(nome);
        List.of(campos).forEach(campo -> index.on(campo, Sort.Direction.ASC));
        return index;
    }

    private void criar(Class<?> colecao, Index index) {
        try {
            mongoTemplate.indexOps(colecao).createIndex(index);
        } catch (RuntimeException e) {
            log.warn("Não foi possível criar um índice de comissões: {}", motivo(e));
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
