package com.example.demo.service;

import com.example.demo.dto.ConvenioDTOs.AlterarTabela;
import com.example.demo.dto.ConvenioDTOs.TabelaParticular;
import com.example.demo.model.Clinica;
import com.example.demo.model.ItemTabelaConvenio;
import com.example.demo.model.User;
import com.example.demo.security.AuthContextHelper;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

/** Tabela de preços particular da clínica (docs/contrato-tabela-convenio.md, seção 8): mesma estrutura da tabela do convênio. */
@Service
public class TabelaParticularService {

    static final String MSG_SO_DONO = "Somente o proprietário ou sócio pode alterar a tabela de preços particular.";

    private final MongoTemplate mongoTemplate;

    public TabelaParticularService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public TabelaParticular consultar() {
        Query q = Query.query(Criteria.where("id").is(AuthContextHelper.currentClinicaId()));
        q.fields().include("tabelaValoresParticular", "tabelaParticularVigenteDesde");
        Clinica c = mongoTemplate.findOne(q, Clinica.class);
        List<ItemTabelaConvenio> itens = c == null || c.getTabelaValoresParticular() == null ? List.of() : c.getTabelaValoresParticular();
        return new TabelaParticular(c == null ? null : c.getTabelaParticularVigenteDesde(), itens);
    }

    /** Substitui a tabela inteira; lista vazia apaga. Só proprietário ou sócio. */
    public TabelaParticular alterar(AlterarTabela pedido) {
        User quem = AuthContextHelper.currentUser();
        if (!quem.temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_SO_DONO);
        }
        LocalDate vigente = ConvenioService.vigencia(pedido);
        List<ItemTabelaConvenio> itens = ConvenioService.itensValidados(pedido);
        Update u = new Update().set("tabelaValoresParticular", itens);
        if (vigente == null) {
            u.unset("tabelaParticularVigenteDesde");
        } else {
            u.set("tabelaParticularVigenteDesde", vigente);
        }
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(AuthContextHelper.currentClinicaId())), u, Clinica.class);
        return consultar();
    }
}
