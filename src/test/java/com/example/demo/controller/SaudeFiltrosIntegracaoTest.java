package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.service.AssinaturaService;
import com.example.demo.service.UserLookupService;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * A saúde não passa pelos filtros de login e de assinatura: com JWT válido de clínica ativa ou bloqueada responde só pelo
 * ping, e com o Mongo fora responde 503 DOWN em vez de 500.
 */
@SpringBootTest(properties = "spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_saude_filtros")
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class SaudeFiltrosIntegracaoTest extends AssinaturaTestBase {

    @MockitoSpyBean UserLookupService userLookupService;
    @MockitoSpyBean AssinaturaService assinaturaService;
    @MockitoSpyBean MongoTemplate mongoEspiao;
    @Autowired SaudeController saude;

    @BeforeEach
    @AfterEach
    void limparCacheDaSaude() {
        ReflectionTestUtils.setField(saude, "ultimo", null);
        ReflectionTestUtils.setField(saude, "emAndamento", null);
        ReflectionTestUtils.setField(saude, "iniciadoDoUltimo", Long.MIN_VALUE);
        reset(userLookupService, assinaturaService, mongoEspiao);
    }

    private void up(MockHttpServletResponse r) throws Exception {
        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals("{\"status\":\"UP\"}", r.getContentAsString());
    }

    @Test
    void clinicaAtiva_JwtValido_UpSemConsultarLoginNemAssinatura() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), HOJE.plusDays(20));
        User dona = usuario(c, RoleEnum.PROPRIETARIO);
        clearInvocations(userLookupService, assinaturaService);

        for (int i = 0; i < 3; i++) {
            up(get(SaudeController.CAMINHO, dona));
        }
        verify(userLookupService, never()).buscarPorEmail(anyString(), anyString());
        verify(assinaturaService, never()).vigente(anyString());
        assertEquals(200, get("/api/usuarios/me", dona).getStatus(), "o mesmo token vale nas outras rotas");
    }

    @Test
    void clinicaComTesteVencido_JwtValido_Up_EnquantoAsOutrasRotasDao402() throws Exception {
        Clinica c = clinica();
        assinatura(c, b -> b.status(StatusAssinaturaEnum.TRIAL).trialInicio(HOJE.minusDays(20)).trialFim(HOJE.minusDays(13)));
        User dona = usuario(c, RoleEnum.PROPRIETARIO);

        assertEquals(402, get("/api/pacientes", dona).getStatus(), "clínica de fato bloqueada");
        up(get(SaudeController.CAMINHO, dona));
        String token = "Bearer " + tokenService.generateToken(dona, c.getCodigo(), c.getNome());
        up(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get(java.net.URI.create("/api/public/%73aude")).header("Authorization", token)).andReturn().getResponse());
    }

    @Test
    void mongoFora_JwtValido_503DownEmVezDe500() throws Exception {
        Clinica c = clinica();
        ativa(c, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), HOJE.plusDays(20));
        User dona = usuario(c, RoleEnum.PROPRIETARIO);
        String token = "Bearer " + tokenService.generateToken(dona, c.getCodigo(), c.getNome());

        DataAccessResourceFailureException fora = new DataAccessResourceFailureException("Mongo fora");
        doThrow(fora).when(userLookupService).buscarPorEmail(anyString(), anyString());
        doThrow(fora).when(assinaturaService).vigente(anyString());
        doThrow(fora).when(mongoEspiao).executeCommand(any(Document.class));

        MockHttpServletResponse r = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get(SaudeController.CAMINHO).header("Authorization", token)).andReturn().getResponse();
        assertEquals(503, r.getStatus(), r.getContentAsString());
        assertEquals("{\"status\":\"DOWN\"}", r.getContentAsString());
    }
}
