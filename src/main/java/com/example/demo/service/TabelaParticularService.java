package com.example.demo.service;

import com.example.demo.dto.ConvenioDTOs.AlterarTabela;
import com.example.demo.dto.ConvenioDTOs.TabelaParticular;
import com.example.demo.model.Clinica;
import com.example.demo.model.ItemTabelaConvenio;
import com.example.demo.security.AuthContextHelper;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/** Tabela de preços particular da clínica (docs/contrato-tabela-convenio.md, seção 8): mesma estrutura da tabela do convênio. */
@Service
public class TabelaParticularService {


    private final MongoTemplate mongoTemplate;
    private final HistoricoTabelaService historicoTabelaService;

    public TabelaParticularService(MongoTemplate mongoTemplate, HistoricoTabelaService historicoTabelaService) {
        this.mongoTemplate = mongoTemplate;
        this.historicoTabelaService = historicoTabelaService;
    }

    public TabelaParticular consultar() {
        Query q = Query.query(Criteria.where("id").is(AuthContextHelper.currentClinicaId()));
        q.fields().include("tabelaValoresParticular", "tabelaParticularVigenteDesde", "tabelaParticularAlteradaPor",
                "tabelaParticularAlteradaEm");
        Clinica c = mongoTemplate.findOne(q, Clinica.class);
        List<ItemTabelaConvenio> itens = c == null || c.getTabelaValoresParticular() == null ? List.of() : c.getTabelaValoresParticular();
        return new TabelaParticular(c == null ? null : c.getTabelaParticularVigenteDesde(), itens,
                c == null ? null : c.getTabelaParticularAlteradaPor(), c == null ? null : c.getTabelaParticularAlteradaEm());
    }

    /** Substitui a tabela inteira; lista vazia apaga. Quem altera: permissão TABELA_PRECOS (SecurityConfig). */
    public TabelaParticular alterar(AlterarTabela pedido) {
        LocalDate vigente = ConvenioService.vigencia(pedido);
        List<ItemTabelaConvenio> itens = ConvenioService.itensValidados(pedido);
        return gravar(consultar(), itens, vigente);
    }

    public com.example.demo.dto.ConvenioDTOs.ReajusteParticular reajustar(com.example.demo.dto.ConvenioDTOs.Reajuste pedido) {
        TabelaParticular atual = consultar();
        ConvenioService.ResultadoReajuste r = ConvenioService.reajustar(atual.itens(), pedido, atual.tabelaVigenteDesde());
        if (Boolean.TRUE.equals(pedido.simular())) {
            return new com.example.demo.dto.ConvenioDTOs.ReajusteParticular(r.alterados(),
                    new TabelaParticular(r.vigencia(), r.itens(), atual.tabelaAlteradaPor(), atual.tabelaAlteradaEm()));
        }
        return new com.example.demo.dto.ConvenioDTOs.ReajusteParticular(r.alterados(), gravar(atual, r.itens(), r.vigencia()));
    }

    public List<com.example.demo.dto.ConvenioDTOs.ResumoVersao> historico() {
        return historicoTabelaService.listar(AuthContextHelper.currentClinicaId(), null);
    }

    public com.example.demo.dto.ConvenioDTOs.DetalheVersao versao(String versaoId) {
        return historicoTabelaService.detalhe(AuthContextHelper.currentClinicaId(), null, versaoId);
    }


    /** Grava com autor e data e guarda a versão anterior se a vigência avançou (seção 9.2). */
    private TabelaParticular gravar(TabelaParticular atual, List<ItemTabelaConvenio> itens, LocalDate vigente) {
        java.time.LocalDateTime agora = java.time.LocalDateTime.now(com.example.demo.util.FusoBrasil.ZONA).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Update u = new Update().set("tabelaValoresParticular", itens)
                .set("tabelaParticularAlteradaPor", AuthContextHelper.currentUser().getName())
                .set("tabelaParticularAlteradaEm", agora);
        if (vigente == null) {
            u.unset("tabelaParticularVigenteDesde");
        } else {
            u.set("tabelaParticularVigenteDesde", vigente);
        }
        String clinicaId = AuthContextHelper.currentClinicaId();
        // Proteção otimista: só grava se ninguém gravou a tabela depois da leitura
        ConvenioService.exigirSemConcorrencia(mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(clinicaId)
                .and("tabelaParticularAlteradaEm").is(atual.tabelaAlteradaEm())), u, Clinica.class));
        historicoTabelaService.arquivarSeNovaVigencia(clinicaId, null, new HistoricoTabelaService.Atual(atual.itens(),
                atual.tabelaVigenteDesde(), atual.tabelaAlteradaPor(), atual.tabelaAlteradaEm()), vigente);
        return consultar();
    }
}
