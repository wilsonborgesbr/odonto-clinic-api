package com.example.demo.service;

import com.example.demo.enums.EventoOrcamentoEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.model.Orcamento;
import com.example.demo.repository.OrcamentoRepository;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

/**
 * A ligação entre um orçamento e a versão ou cópia que toma o lugar dele ({@code origemId} e {@code sucessorId}).
 * Toda gravação é condicionada: só ENVIADO passa a SUBSTITUIDO, e recusado, aprovado, em aprovação ou em correção
 * nunca têm a situação sobrescrita.
 */
@Component
class OrcamentoLigacao {

    private final OrcamentoRepository orcamentos;
    private final MongoTemplate mongoTemplate;

    OrcamentoLigacao(OrcamentoRepository orcamentos, MongoTemplate mongoTemplate) {
        this.orcamentos = orcamentos;
        this.mongoTemplate = mongoTemplate;
    }

    /** Primeiro passo do envio. Repetir o envio depois de uma queda conclui o que faltou. */
    void marcar(Orcamento rascunho) {
        Orcamento original = original(rascunho);
        if (rascunho.getRestanteDaAprovacaoId() != null) {
            marcarRestante(rascunho);
            return;
        }
        if (original == null || rascunho.getId().equals(original.getSucessorId())) {
            return;
        }
        if (!ehNovaVersao(rascunho, original)) {
            marcarSeLivre(original, rascunho.getId());
        } else if (!substituir(original, rascunho.getId())
                && !marcarSeLivre(original, rascunho.getId(), StatusOrcamentoEnum.RECUSADO)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A versão anterior já foi respondida ou substituída. Este rascunho só pode ser excluído.");
        }
    }

    /** A cópia dos itens não aprovados só é enviada enquanto a mesma aprovação valer, e uma vez só. */
    private void marcarRestante(Orcamento rascunho) {
        Query mesmaAprovacao = Query.query(Criteria.where("id").is(rascunho.getOrigemId())
                .and("clinicaId").is(rascunho.getClinicaId())
                .and("status").is(StatusOrcamentoEnum.APROVADO_PARCIAL)
                .and("aprovacao.id").is(rascunho.getRestanteDaAprovacaoId())
                .and("sucessorId").in(null, rascunho.getId()));
        if (mongoTemplate.updateFirst(mesmaAprovacao, comSucessor(rascunho.getId()), Orcamento.class).getMatchedCount() == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "O orçamento original mudou depois desta cópia. Exclua este rascunho e duplique novamente.");
        }
    }

    /** Depois de enviado: confere se a ligação continua gravada e a refaz. */
    void refazer(Orcamento enviado) {
        Orcamento original = original(enviado);
        if (original == null) {
            return;
        }
        if (!ehNovaVersao(enviado, original) || !substituir(original, enviado.getId())) {
            marcarSeLivre(original, enviado.getId());
        }
    }

    /**
     * O segundo passo do envio foi recusado. Se o documento continua rascunho (ou foi excluído), a ligação sai; se outro
     * pedido o enviou, ela fica.
     */
    void desfazerSeNaoEnviado(Orcamento rascunho) {
        if (refazerSeEnviado(rascunho)) {
            return;
        }
        desfazer(rascunho);
        // Outro envio pode ter concluído enquanto a ligação saía
        refazerSeEnviado(rascunho);
    }

    boolean refazerSeEnviado(Orcamento rascunho) {
        var enviado = orcamentos.findByIdAndClinicaId(rascunho.getId(), rascunho.getClinicaId())
                .filter(o -> o.getStatus() != StatusOrcamentoEnum.RASCUNHO);
        enviado.ifPresent(this::refazer);
        return enviado.isPresent();
    }

    /** Tira a ligação para este rascunho e, se ele tinha substituído a versão anterior, devolve-a a ENVIADO. */
    void desfazer(Orcamento rascunho) {
        if (rascunho.getOrigemId() == null) {
            return;
        }
        Query ligado = Query.query(Criteria.where("id").is(rascunho.getOrigemId())
                .and("clinicaId").is(rascunho.getClinicaId()).and("sucessorId").is(rascunho.getId()));
        Update volta = semSucessor().set("status", StatusOrcamentoEnum.ENVIADO)
                .push("historico", evento(EventoOrcamentoEnum.SUBSTITUICAO_DESFEITA));
        if (mongoTemplate.updateFirst(Query.of(ligado).addCriteria(Criteria.where("status").is(StatusOrcamentoEnum.SUBSTITUIDO)),
                volta, Orcamento.class).getModifiedCount() == 0) {
            mongoTemplate.updateFirst(ligado, semSucessor(), Orcamento.class);
        }
    }

    private Orcamento original(Orcamento rascunho) {
        if (rascunho.getOrigemId() == null) {
            return null;
        }
        return orcamentos.findByIdAndClinicaId(rascunho.getOrigemId(), rascunho.getClinicaId()).orElse(null);
    }

    private static boolean ehNovaVersao(Orcamento rascunho, Orcamento original) {
        return original.getNumero().equals(rascunho.getNumero());
    }

    private boolean substituir(Orcamento anterior, String sucessorId) {
        return gravar(anterior, Criteria.where("status").is(StatusOrcamentoEnum.ENVIADO).and("sucessorId").is(null),
                comSucessor(sucessorId).set("status", StatusOrcamentoEnum.SUBSTITUIDO)
                        .push("historico", evento(EventoOrcamentoEnum.SUBSTITUIDO)));
    }

    /** Só o sucessor, sem mudar a situação; o que já existir é mantido. Com {@code situacoes}, só nelas. */
    private boolean marcarSeLivre(Orcamento original, String sucessorId, StatusOrcamentoEnum... situacoes) {
        Criteria livre = Criteria.where("sucessorId").is(null);
        if (situacoes.length > 0) {
            livre.and("status").in((Object[]) situacoes);
        }
        return gravar(original, livre, comSucessor(sucessorId));
    }

    private boolean gravar(Orcamento o, Criteria condicao, Update update) {
        Query query = Query.query(Criteria.where("id").is(o.getId()).and("clinicaId").is(o.getClinicaId())).addCriteria(condicao);
        return mongoTemplate.updateFirst(query, update, Orcamento.class).getModifiedCount() > 0;
    }

    private static Update comSucessor(String sucessorId) {
        return new Update().set("sucessorId", sucessorId).set("updatedAt", LocalDateTime.now()).inc("revisao", 1);
    }

    private static Update semSucessor() {
        return new Update().unset("sucessorId").set("updatedAt", LocalDateTime.now()).inc("revisao", 1);
    }

    private static Orcamento.Evento evento(EventoOrcamentoEnum tipo) {
        return new Orcamento.Evento(tipo, OrcamentoService.eu(), null, null, null);
    }
}
