package com.example.demo.service;

import com.example.demo.dto.ConvenioDTOs.DetalheVersao;
import com.example.demo.dto.ConvenioDTOs.ResumoVersao;
import com.example.demo.model.ItemTabelaConvenio;
import com.example.demo.model.VersaoTabelaPrecos;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Histórico de vigências das tabelas de preços (docs/contrato-tabela-convenio.md, seção 9.2). */
@Service
public class HistoricoTabelaService {

    static final int MAX_VERSOES = 24;
    static final String MSG_VERSAO = "Versão da tabela não encontrada.";

    private final MongoTemplate mongoTemplate;

    public HistoricoTabelaService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** Dados da tabela atual antes da gravação. */
    public record Atual(List<ItemTabelaConvenio> itens, LocalDate vigenteDesde, String alteradaPor, LocalDateTime alteradaEm) {}

    /**
     * Guarda a tabela atual quando a nova vigência é posterior a ela (ou ela não tem vigência). Mesma data, data anterior
     * ou sem data é correção da versão atual. Mantém só as últimas {@value #MAX_VERSOES}.
     */
    public void arquivarSeNovaVigencia(String clinicaId, String convenioId, Atual atual, LocalDate novaVigencia) {
        if (novaVigencia == null || atual.itens() == null || atual.itens().isEmpty()
                || (atual.vigenteDesde() != null && !novaVigencia.isAfter(atual.vigenteDesde()))) {
            return;
        }
        mongoTemplate.insert(VersaoTabelaPrecos.builder()
                .clinicaId(clinicaId)
                .convenioId(convenioId)
                .vigenteDesde(atual.vigenteDesde())
                .vigenteAte(novaVigencia.minusDays(1))
                .itens(atual.itens())
                .alteradaPor(atual.alteradaPor())
                .alteradaEm(atual.alteradaEm())
                .arquivadaEm(LocalDateTime.now(com.example.demo.util.FusoBrasil.ZONA))
                .build());
        Query antigas = daTabela(clinicaId, convenioId).with(ordem()).skip(MAX_VERSOES);
        antigas.fields().include("id");
        List<String> ids = mongoTemplate.find(antigas, VersaoTabelaPrecos.class).stream().map(VersaoTabelaPrecos::getId).toList();
        if (!ids.isEmpty()) {
            mongoTemplate.remove(Query.query(Criteria.where("clinicaId").is(clinicaId).and("id").in(ids)), VersaoTabelaPrecos.class);
        }
    }

    public List<ResumoVersao> listar(String clinicaId, String convenioId) {
        Query q = daTabela(clinicaId, convenioId).with(ordem());
        return mongoTemplate.find(q, VersaoTabelaPrecos.class).stream().map(HistoricoTabelaService::resumo).toList();
    }

    public DetalheVersao detalhe(String clinicaId, String convenioId, String versaoId) {
        VersaoTabelaPrecos v = mongoTemplate.findOne(daTabela(clinicaId, convenioId).addCriteria(Criteria.where("id").is(versaoId)),
                VersaoTabelaPrecos.class);
        if (v == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_VERSAO);
        }
        return new DetalheVersao(v.getId(), v.getVigenteDesde(), v.getVigenteAte(), quantidade(v), v.getAlteradaPor(), v.getAlteradaEm(),
                v.getItens() == null ? List.of() : v.getItens());
    }

    private static ResumoVersao resumo(VersaoTabelaPrecos v) {
        return new ResumoVersao(v.getId(), v.getVigenteDesde(), v.getVigenteAte(), quantidade(v), v.getAlteradaPor(), v.getAlteradaEm());
    }

    private static int quantidade(VersaoTabelaPrecos v) {
        return v.getItens() == null ? 0 : v.getItens().size();
    }

    private static Query daTabela(String clinicaId, String convenioId) {
        return Query.query(Criteria.where("clinicaId").is(clinicaId).and("convenioId").is(convenioId));
    }

    private static Sort ordem() {
        return Sort.by(Sort.Order.desc("arquivadaEm"), Sort.Order.desc("id"));
    }
}
