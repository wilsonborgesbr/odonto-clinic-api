package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.Convenio;
import com.example.demo.model.User;
import com.example.demo.repository.ConvenioRepository;
import com.example.demo.service.TabelaParticularService;
import com.example.demo.util.FusoBrasil;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.mockito.Mockito;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import tools.jackson.databind.JsonNode;

/** Tabelas de preços: proteção contra gravação simultânea e histórico de convênio inativo (seção 9). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_tabela_concorrencia",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class TabelaPrecosConcorrenciaIntegracaoTest extends AssinaturaTestBase {

    private static final String MSG = "Não foi possível salvar: a tabela foi alterada por outra pessoa. Atualize a página e tente novamente.";
    private static final String PARTICULAR = "/api/clinica/tabela-valores-particular";

    @MockitoSpyBean ConvenioRepository convenioRepository;
    @MockitoSpyBean TabelaParticularService tabelaParticularService;

    private Clinica pro;
    private User dono;

    @BeforeEach
    void preparar() {
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), FusoBrasil.hoje().plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
    }

    @AfterEach
    void limpar() {
        Mockito.reset(convenioRepository, tabelaParticularService);
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private void conflito(MockHttpServletResponse r) throws Exception {
        assertEquals(409, r.getStatus(), r.getContentAsString());
        assertEquals(MSG, json(r).get("mensagem").asString());
    }

    /** Devolve o convênio lido e, logo depois da leitura, simula outra pessoa gravando a tabela. */
    private void outraPessoaGravaDepoisDaLeituraDoConvenio(String id) {
        doAnswer(inv -> {
            Optional<Convenio> lido = Optional.ofNullable(mongoTemplate.findOne(Query.query(Criteria.where("id").is(id)
                    .and("clinicaId").is(inv.getArgument(1))), Convenio.class));
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id)),
                    new Update().set("tabelaAlteradaEm", LocalDateTime.now().plusMinutes(1)), Convenio.class);
            return lido;
        }).when(convenioRepository).findByIdAndClinicaId(eq(id), any());
    }

    @Test
    void convenio_GravacaoEReajusteSimultaneosDao409EHistoricoValeParaInativo() throws Exception {
        String id = json(chamar(HttpMethod.POST, "/api/convenios", dono, "{\"nome\":\"Odonto Sul\"}")).get("id").asString();
        String url = "/api/convenios/" + id + "/tabela-valores";
        String corpo = "{\"tabelaVigenteDesde\":\"%s\",\"itens\":[{\"nomeProcedimento\":\"PROFILAXIA\",\"valorCentavos\":%d}]}";
        ok(chamar(HttpMethod.PUT, url, dono, corpo.formatted("2027-01-01", 10000)));
        ok(chamar(HttpMethod.PUT, url, dono, corpo.formatted("2027-01-01", 11000)));

        outraPessoaGravaDepoisDaLeituraDoConvenio(id);
        conflito(chamar(HttpMethod.PUT, url, dono, corpo.formatted("2027-07-01", 12000)));
        conflito(chamar(HttpMethod.POST, url + "/reajuste", dono, "{\"percentual\":10,\"tabelaVigenteDesde\":\"2027-07-01\"}"));
        Mockito.reset(convenioRepository);
        Convenio gravado = mongoTemplate.findById(id, Convenio.class);
        assertEquals(11000, gravado.getTabelaValores().get(0).getValorCentavos(), "nada gravado no conflito");
        assertEquals(0, ok(chamar(HttpMethod.GET, url + "/historico", dono, null)).size(), "nem histórico");

        ok(chamar(HttpMethod.POST, url + "/reajuste", dono, "{\"percentual\":10,\"tabelaVigenteDesde\":\"2027-07-01\"}"));
        String versao = ok(chamar(HttpMethod.GET, url + "/historico", dono, null)).get(0).get("id").asString();

        // Convênio inativo: o histórico continua consultável
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/convenios/" + id, dono, null).getStatus());
        assertEquals(1, ok(chamar(HttpMethod.GET, url + "/historico", dono, null)).size());
        assertEquals(11000, ok(chamar(HttpMethod.GET, url + "/historico/" + versao, dono, null)).get("itens").get(0)
                .get("valorCentavos").asLong());
        assertEquals(404, chamar(HttpMethod.POST, url + "/reajuste", dono, "{\"percentual\":10}").getStatus(), "inativo não reajusta");
    }

    @Test
    void particular_GravacaoEReajusteSimultaneosDao409ComUmaLeituraSo() throws Exception {
        String corpo = "{\"tabelaVigenteDesde\":\"2027-01-01\",\"itens\":[{\"nomeProcedimento\":\"PROFILAXIA\",\"valorCentavos\":%d}]}";
        ok(chamar(HttpMethod.PUT, PARTICULAR, dono, corpo.formatted(10000)));

        Mockito.clearInvocations(tabelaParticularService);
        doAnswer(inv -> {
            Object lido = inv.callRealMethod();
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(pro.getId())),
                    new Update().set("tabelaParticularAlteradaEm", LocalDateTime.now().plusMinutes(1)), Clinica.class);
            return lido;
        }).when(tabelaParticularService).consultar();
        conflito(chamar(HttpMethod.PUT, PARTICULAR, dono, corpo.formatted(12000)));
        conflito(chamar(HttpMethod.POST, PARTICULAR + "/reajuste", dono, "{\"percentual\":10}"));
        Mockito.verify(tabelaParticularService, Mockito.times(2)).consultar();
        Mockito.reset(tabelaParticularService);

        assertEquals(10000, ok(chamar(HttpMethod.GET, PARTICULAR, dono, null)).get("itens").get(0).get("valorCentavos").asLong());
        assertEquals(11000, ok(chamar(HttpMethod.POST, PARTICULAR + "/reajuste", dono, "{\"percentual\":10}")).get("tabela")
                .get("itens").get(0).get("valorCentavos").asLong());
    }
}
