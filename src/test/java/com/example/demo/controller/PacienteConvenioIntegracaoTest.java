package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.*;

/** Dados do convênio no cadastro do paciente: carteirinha, plano, validade e titular, todos opcionais. */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_paciente_convenio",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class PacienteConvenioIntegracaoTest extends AssinaturaTestBase {

    private static int sequencia;
    private Clinica clinicaA;
    private User donoA;
    private User donoB;

    @BeforeEach
    void preparar() {
        clinicaA = clinica();
        ativa(clinicaA, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinicaA.getId(), FusoBrasil.hoje().plusDays(30));
        donoA = usuario(clinicaA, RoleEnum.PROPRIETARIO);
        Clinica clinicaB = clinica();
        ativa(clinicaB, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinicaB.getId(), FusoBrasil.hoje().plusDays(30));
        donoB = usuario(clinicaB, RoleEnum.PROPRIETARIO);
    }

    private static String cpf() {
        String base = String.format("%09d", 200000000 + ++sequencia);
        for (int n = 0; n < 2; n++) {
            int soma = 0;
            for (int i = 0; i < base.length(); i++) {
                soma += (base.charAt(i) - '0') * (base.length() + 1 - i);
            }
            int resto = soma * 10 % 11;
            base += resto == 10 ? 0 : resto;
        }
        return base;
    }

    private static String corpo(String cpf, String tipo, String convenio) {
        return "{\"nomeCompleto\":\"Maria Souza\",\"cpf\":\"" + cpf + "\",\"sexo\":\"FEMININO\",\"tipoPaciente\":\"" + tipo + "\""
                + (convenio == null ? "" : "," + convenio) + "}";
    }

    private Document gravado(String id) {
        return mongoTemplate.getCollection("pacientes").find(new Document("_id", new ObjectId(id))).first();
    }

    private JsonNode criado(MockHttpServletResponse r) throws Exception {
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    @Test
    void criar_EditarELimpar_OsQuatroCampos() throws Exception {
        String cpf = cpf();
        JsonNode p = criado(chamar(HttpMethod.POST, "/api/pacientes", donoA, corpo(cpf, "CONVENIO",
                "\"numeroCarteirinha\":\"  0012 3456 7890  \",\"planoConvenio\":\" Odonto  Plus \",\"validadeCarteirinha\":\"2027-06-30\","
                        + "\"titularConvenio\":\"João Souza\"")));
        assertEquals("0012 3456 7890", p.get("numeroCarteirinha").asString());
        assertEquals("Odonto Plus", p.get("planoConvenio").asString());
        assertEquals("2027-06-30", p.get("validadeCarteirinha").asString());
        assertEquals("João Souza", p.get("titularConvenio").asString());
        String id = p.get("id").asString();
        assertEquals("Odonto Plus", gravado(id).getString("planoConvenio"));

        JsonNode editado = json(chamar(HttpMethod.PUT, "/api/pacientes/" + id, donoA, corpo(cpf, "CONVENIO",
                "\"numeroCarteirinha\":\"999\",\"planoConvenio\":\"Odonto Master\",\"validadeCarteirinha\":\"2025-01-31\"")));
        assertEquals("999", editado.get("numeroCarteirinha").asString());
        assertEquals("Odonto Master", editado.get("planoConvenio").asString());
        assertEquals("2025-01-31", editado.get("validadeCarteirinha").asString(), "carteirinha vencida também é aceita");
        assertTrue(editado.get("titularConvenio") == null || editado.get("titularConvenio").isNull(), "ausente na edição limpa");

        JsonNode limpo = json(chamar(HttpMethod.PUT, "/api/pacientes/" + id, donoA, corpo(cpf, "PARTICULAR",
                "\"numeroCarteirinha\":\"\",\"planoConvenio\":\"   \",\"validadeCarteirinha\":null,\"titularConvenio\":\"\"")));
        for (String campo : new String[]{"numeroCarteirinha", "planoConvenio", "validadeCarteirinha", "titularConvenio"}) {
            assertTrue(limpo.get(campo) == null || limpo.get(campo).isNull(), campo + ": " + limpo);
            assertNull(gravado(id).get(campo), campo);
        }
    }

    @Test
    void particularSemOsCampos_ContinuaComoAntes() throws Exception {
        JsonNode p = criado(chamar(HttpMethod.POST, "/api/pacientes", donoA, corpo(cpf(), "PARTICULAR", null)));
        Document doc = gravado(p.get("id").asString());
        for (String campo : new String[]{"numeroCarteirinha", "planoConvenio", "validadeCarteirinha", "titularConvenio"}) {
            assertFalse(doc.containsKey(campo), campo);
        }
        assertEquals(200, get("/api/pacientes/" + p.get("id").asString(), donoA).getStatus());
    }

    @Test
    void validacao_TamanhoMaximoEDataInvalida() throws Exception {
        String[][] casos = {
                {"numeroCarteirinha", "x".repeat(41), "O número da carteirinha deve ter no máximo 40 caracteres."},
                {"planoConvenio", "x".repeat(81), "O plano do convênio deve ter no máximo 80 caracteres."},
                {"titularConvenio", "x".repeat(121), "O nome do titular deve ter no máximo 120 caracteres."}};
        for (String[] caso : casos) {
            MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/pacientes", donoA,
                    corpo(cpf(), "CONVENIO", "\"" + caso[0] + "\":\"" + caso[1] + "\""));
            assertEquals(400, r.getStatus(), r.getContentAsString());
            assertEquals(caso[2], json(r).get("mensagem").get(caso[0]).asString());
        }
        assertEquals(201, chamar(HttpMethod.POST, "/api/pacientes", donoA, corpo(cpf(), "CONVENIO",
                "\"numeroCarteirinha\":\"" + "9".repeat(40) + "\",\"planoConvenio\":\"" + "p".repeat(80) + "\",\"titularConvenio\":\""
                        + "t".repeat(120) + "\"")).getStatus(), "no limite é aceito");
        for (String data : new String[]{"2027-02-30", "30/06/2027", "amanhã"}) {
            MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/pacientes", donoA,
                    corpo(cpf(), "CONVENIO", "\"validadeCarteirinha\":\"" + data + "\""));
            assertEquals(400, r.getStatus(), data);
        }
        assertEquals(0, mongoTemplate.getCollection("pacientes").countDocuments(new Document("clinicaId", clinicaA.getId())
                .append("validadeCarteirinha", new Document("$exists", true))));
    }

    @Test
    void outraClinica_NaoVeNemEdita() throws Exception {
        String cpf = cpf();
        String id = criado(chamar(HttpMethod.POST, "/api/pacientes", donoA, corpo(cpf, "CONVENIO",
                "\"numeroCarteirinha\":\"SEGREDO-123\",\"titularConvenio\":\"Titular Secreto\""))).get("id").asString();
        MockHttpServletResponse lido = get("/api/pacientes/" + id, donoB);
        assertEquals(404, lido.getStatus());
        assertFalse(lido.getContentAsString().contains("SEGREDO"));
        assertEquals(404, chamar(HttpMethod.PUT, "/api/pacientes/" + id, donoB, corpo(cpf, "CONVENIO",
                "\"numeroCarteirinha\":\"trocado\"")).getStatus());
        assertEquals("SEGREDO-123", gravado(id).getString("numeroCarteirinha"));
    }
}
