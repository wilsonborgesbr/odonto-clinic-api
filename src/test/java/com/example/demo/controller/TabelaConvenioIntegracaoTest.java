package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.User;
import com.example.demo.service.ComissaoService;
import com.example.demo.util.FusoBrasil;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import tools.jackson.databind.JsonNode;

/** Tabela de preços por convênio, fatia 1 (docs/contrato-tabela-convenio.md). */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_tabela_convenio",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class TabelaConvenioIntegracaoTest extends AssinaturaTestBase {

    private static final LocalDate HOJE = LocalDate.of(2026, 12, 2);
    private static final String MSG_VALOR = "Informe um valor maior que zero e de até R$ 100.000,00.";

    @Autowired ComissaoService comissaoService;

    private Clinica pro;
    private User dono;
    private User recepcao;
    private String sul;
    private String norte;

    @BeforeEach
    void preparar() throws Exception {
        ReflectionTestUtils.setField(comissaoService, "relogio",
                Clock.fixed(HOJE.atTime(12, 0).atZone(FusoBrasil.ZONA).toInstant(), FusoBrasil.ZONA));
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        recepcao = usuario(pro, RoleEnum.RECEPCIONISTA);
        recepcao.setPermissoes(EnumSet.of(PermissaoEnum.PACIENTES, PermissaoEnum.PROCEDIMENTOS));
        recepcao = userRepository.save(recepcao);
        sul = convenio("Odonto Sul");
        norte = convenio("Odonto Norte");
    }

    @AfterEach
    void restaurar() {
        ReflectionTestUtils.setField(comissaoService, "relogio", Clock.systemUTC());
    }

    private String convenio(String nome) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/convenios", dono, "{\"nome\":\"" + nome + "\","
                + "\"tabelaValores\":[{\"nomeProcedimento\":\"PROFILAXIA\",\"valorCentavos\":1}],\"tabelaVigenteDesde\":\"2020-01-01\"}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        JsonNode c = json(r);
        assertEquals(0, c.get("tabelaValores").size(), "a tabela não vem pelo cadastro");
        assertTrue(c.get("tabelaVigenteDesde").isNull());
        return c.get("id").asString();
    }

    private MockHttpServletResponse tabela(String id, User quem, String corpo) throws Exception {
        return chamar(HttpMethod.PUT, "/api/convenios/" + id + "/tabela-valores", quem, corpo);
    }

    private MockHttpServletResponse copiar(String id, String corpo) throws Exception {
        return chamar(HttpMethod.POST, "/api/convenios/" + id + "/tabela-valores/copiar", dono, corpo);
    }

    private static String item(String nome, String valor, String tuss) {
        return "{\"nomeProcedimento\":\"" + nome + "\",\"valorCentavos\":" + valor + (tuss == null ? "" : ",\"codigoTuss\":\"" + tuss + "\"") + "}";
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private static long valorDe(JsonNode convenio, String nome) {
        for (JsonNode i : convenio.get("tabelaValores")) {
            if (nome.equals(i.get("nomeProcedimento").asString())) {
                return i.get("valorCentavos").asLong();
            }
        }
        return -1;
    }

    private Paciente paciente(Paciente.TipoPaciente tipo, String convenioId) {
        return mongoTemplate.save(Paciente.builder().clinicaId(pro.getId()).nomeCompleto("Maria " + tipo).ativo(true)
                .tipoPaciente(tipo).convenioId(convenioId).build());
    }

    private JsonNode criarProcedimento(Paciente p, String extra) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/procedimentos", dono, "{\"pacienteId\":\"" + p.getId()
                + "\",\"nomeProcedimento\":\"PROFILAXIA\",\"dataPrimeiroPagamento\":\"2026-12-10\"" + extra + "}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private long contas(String procId) {
        return mongoTemplate.count(Query.query(Criteria.where("procedimentoId").is(procId)), ContaReceber.class);
    }

    // ───────────── tabela ─────────────

    @Test
    void tabela_SubstituiValidaOrdenaEPreservaNoCadastro() throws Exception {
        JsonNode c = ok(tabela(sul, dono, "{\"tabelaVigenteDesde\":\"2027-01-01\",\"itens\":[" + item("EXTRACAO_SIMPLES", "12000", "  ")
                + "," + item("PROFILAXIA", "8000", " 81000065 ") + "]}"));
        assertEquals("2027-01-01", c.get("tabelaVigenteDesde").asString());
        assertEquals("PROFILAXIA", c.get("tabelaValores").get(0).get("nomeProcedimento").asString(), "na ordem do catálogo");
        assertEquals("81000065", c.get("tabelaValores").get(0).get("codigoTuss").asString());
        assertTrue(c.get("tabelaValores").get(1).get("codigoTuss").isNull(), "TUSS vazio vira nulo");
        assertEquals(12000, valorDe(c, "EXTRACAO_SIMPLES"));

        String um = "{\"itens\":[%s]}";
        campo(tabela(sul, dono, um.formatted(item("NADA", "100", null))), "itens[0].nomeProcedimento", "Selecione o procedimento.");
        campo(tabela(sul, dono, um.formatted("{\"valorCentavos\":100}")), "itens[0].nomeProcedimento", "Selecione o procedimento.");
        campo(tabela(sul, dono, um.formatted(item("PROFILAXIA", "100", null) + "," + item("PROFILAXIA", "200", null))),
                "itens[1].nomeProcedimento", "Já existe um valor para este procedimento na tabela.");
        for (String invalido : new String[]{"0", "-5", "10.5", "10000001", "null"}) {
            campo(tabela(sul, dono, um.formatted(item("PROFILAXIA", invalido, null))), "itens[0].valorCentavos", MSG_VALOR);
        }
        campo(tabela(sul, dono, um.formatted(item("PROFILAXIA", "100", "1".repeat(21)))), "itens[0].codigoTuss",
                "O código TUSS deve ter no máximo 20 caracteres.");
        campo(tabela(sul, dono, "{\"tabelaVigenteDesde\":\"01/01/2027\",\"itens\":[]}"), "tabelaVigenteDesde",
                "Data inválida. Use o formato AAAA-MM-DD.");
        assertEquals(2, ok(chamar(HttpMethod.GET, "/api/convenios/" + sul, dono, null)).get("tabelaValores").size(), "erro não grava");
        ok(tabela(sul, dono, um.formatted(item("PROFILAXIA", "10000000", "1".repeat(20)))));

        // O PUT do cadastro não mexe na tabela
        ok(chamar(HttpMethod.PUT, "/api/convenios/" + sul, dono, "{\"nome\":\"Odonto Sul Plus\",\"tabelaDePrecos\":\"Tabela 2027\","
                + "\"tabelaValores\":[],\"tabelaVigenteDesde\":\"2020-01-01\"}"));
        Convenio gravado = mongoTemplate.findById(sul, Convenio.class);
        assertEquals(1, gravado.getTabelaValores().size());
        assertEquals("Tabela 2027", gravado.getTabelaDePrecos());
        assertNull(gravado.getTabelaVigenteDesde(), "a última tabela foi gravada sem vigência");

        assertEquals(403, tabela(sul, recepcao, "{\"itens\":[]}").getStatus());
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
        assertEquals(404, tabela(sul, usuario(outra, RoleEnum.PROPRIETARIO), "{\"itens\":[]}").getStatus());
        assertEquals(0, ok(tabela(sul, dono, "{\"itens\":[]}")).get("tabelaValores").size(), "lista vazia apaga");
    }

    @Test
    void copiar_PreencherVaziosOuSobrescrever() throws Exception {
        ok(tabela(sul, dono, "{\"itens\":[" + item("PROFILAXIA", "8000", "81000065") + "," + item("EXTRACAO_SIMPLES", "12000", null) + "]}"));
        ok(tabela(norte, dono, "{\"tabelaVigenteDesde\":\"2027-02-01\",\"itens\":[" + item("PROFILAXIA", "9000", null) + ","
                + item("SELANTE", "3000", null) + "]}"));

        JsonNode preenchido = ok(copiar(norte, "{\"convenioOrigemId\":\"" + sul + "\",\"modo\":\"PREENCHER_VAZIOS\"}"));
        assertEquals(9000, valorDe(preenchido, "PROFILAXIA"), "o que já existe fica");
        assertEquals(12000, valorDe(preenchido, "EXTRACAO_SIMPLES"));
        assertEquals(3000, valorDe(preenchido, "SELANTE"));
        assertEquals("2027-02-01", preenchido.get("tabelaVigenteDesde").asString());

        JsonNode sobrescrito = ok(copiar(norte, "{\"convenioOrigemId\":\"" + sul + "\",\"modo\":\"SOBRESCREVER\"}"));
        assertEquals(8000, valorDe(sobrescrito, "PROFILAXIA"));
        assertEquals("81000065", sobrescrito.get("tabelaValores").get(0).get("codigoTuss").asString());
        assertEquals(3000, valorDe(sobrescrito, "SELANTE"), "o que só o destino tem fica");
        assertEquals(2, mongoTemplate.findById(sul, Convenio.class).getTabelaValores().size(), "a origem não muda");

        campo(copiar(norte, "{\"convenioOrigemId\":\"" + sul + "\",\"modo\":\"TUDO\"}"), "modo",
                "Modo de cópia inválido. Informe Preencher vazios ou Sobrescrever.");
        campo(copiar(norte, "{\"modo\":\"SOBRESCREVER\"}"), "convenioOrigemId", "Selecione o convênio de origem.");
        campo(copiar(norte, "{\"convenioOrigemId\":\"" + norte + "\",\"modo\":\"SOBRESCREVER\"}"), "convenioOrigemId",
                "Selecione um convênio diferente do atual.");
        Clinica outra = clinica();
        String deFora = mongoTemplate.save(Convenio.builder().clinicaId(outra.getId()).nome("Fora").ativo(true).build()).getId();
        MockHttpServletResponse r = copiar(norte, "{\"convenioOrigemId\":\"" + deFora + "\",\"modo\":\"SOBRESCREVER\"}");
        assertEquals(404, r.getStatus());
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/convenios/" + sul, dono, null).getStatus());
        assertEquals(404, copiar(norte, "{\"convenioOrigemId\":\"" + sul + "\",\"modo\":\"SOBRESCREVER\"}").getStatus(), "origem inativa");
    }

    // ───────────── procedimento ─────────────

    @Test
    void procedimento_ConvenioDoPaciente_ValorDaTabelaComoRetrato_SemContaDoPaciente() throws Exception {
        ok(tabela(sul, dono, "{\"tabelaVigenteDesde\":\"2027-01-01\",\"itens\":[" + item("PROFILAXIA", "8000", "81000065") + "]}"));
        Paciente conveniado = paciente(Paciente.TipoPaciente.CONVENIO, sul);

        JsonNode proc = criarProcedimento(conveniado, "");
        assertEquals(sul, proc.get("convenioId").asString(), "recebe o convênio do paciente");
        assertEquals(80.0, proc.get("valor").asDouble(), "sem valor, vale a tabela");
        assertEquals(0, contas(proc.get("id").asString()));
        ok(tabela(sul, dono, "{\"itens\":[" + item("PROFILAXIA", "9900", null) + "]}"));
        assertEquals(80.0, mongoTemplate.findById(proc.get("id").asString(), Procedimento.class).getValor(), "retrato congelado");
        assertEquals(95.5, criarProcedimento(conveniado, ",\"valor\":95.5").get("valor").asDouble(), "valor informado vale");

        // Misto: com convênio não cobra o paciente; sem convênio, segue particular
        Paciente misto = paciente(Paciente.TipoPaciente.MISTO, sul);
        String comConvenio = criarProcedimento(misto, ",\"convenioId\":\"" + sul + "\"").get("id").asString();
        assertEquals(0, contas(comConvenio));
        assertEquals(99.0, mongoTemplate.findById(comConvenio, Procedimento.class).getValor());
        MockHttpServletResponse gerar = chamar(HttpMethod.POST, "/api/procedimentos/" + comConvenio + "/contas-receber", dono,
                "{\"dataPrimeiroVencimento\":\"2026-12-10\"}");
        assertTrue(gerar.getStatus() == 200 || gerar.getStatus() == 201, gerar.getContentAsString());
        assertEquals(sul, mongoTemplate.findOne(Query.query(Criteria.where("procedimentoId").is(comConvenio)), ContaReceber.class).getConvenioId(),
                "a conta gerada é a do convênio (fatia 2)");
        JsonNode particular = criarProcedimento(misto, ",\"valor\":150");
        assertTrue(particular.get("convenioId").isNull());
        assertEquals(1, contas(particular.get("id").asString()));

        // Edição: ausente mantém, vazio remove, convênio de outra clínica é recusado
        String base = "{\"pacienteId\":\"" + misto.getId() + "\",\"nomeProcedimento\":\"PROFILAXIA\",\"valor\":120";
        JsonNode mantido = ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + comConvenio, dono, base + "}"));
        assertEquals(sul, mantido.get("convenioId").asString());
        assertEquals(120.0, mantido.get("valor").asDouble(), "a edição não recalcula pela tabela");
        assertTrue(ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + comConvenio, dono, base + ",\"convenioId\":\"\"}")).get("convenioId").isNull());
        Clinica outra = clinica();
        String deFora = mongoTemplate.save(Convenio.builder().clinicaId(outra.getId()).nome("Fora").ativo(true).build()).getId();
        MockHttpServletResponse recusado = chamar(HttpMethod.PUT, "/api/procedimentos/" + comConvenio, dono, base + ",\"convenioId\":\"" + deFora + "\"}");
        assertEquals(400, recusado.getStatus());
        assertEquals("Convênio não encontrado.", json(recusado).get("mensagem").asString());
        assertEquals(400, chamar(HttpMethod.POST, "/api/procedimentos", dono, "{\"pacienteId\":\"" + misto.getId()
                + "\",\"nomeProcedimento\":\"PROFILAXIA\",\"convenioId\":\"" + deFora + "\"}").getStatus());

        // Paciente de convênio com cadastro apontando para convênio inexistente: segue sem convênio, sem travar
        Paciente antigo = paciente(Paciente.TipoPaciente.CONVENIO, "000000000000000000000000");
        assertTrue(criarProcedimento(antigo, ",\"valor\":10").get("convenioId").isNull());
    }

    @Test
    void valorSugerido_PelaTabelaDoConvenio() throws Exception {
        ok(tabela(sul, dono, "{\"tabelaVigenteDesde\":\"2027-01-01\",\"itens\":[" + item("PROFILAXIA", "8000", "81000065") + "]}"));
        ok(tabela(norte, dono, "{\"itens\":[" + item("PROFILAXIA", "7000", null) + "]}"));
        Paciente conveniado = paciente(Paciente.TipoPaciente.CONVENIO, sul);
        String url = "/api/procedimentos/valor-sugerido?pacienteId=" + conveniado.getId() + "&nomeProcedimento=";

        JsonNode s = ok(chamar(HttpMethod.GET, url + "PROFILAXIA", recepcao, null));
        assertEquals(sul, s.get("convenioId").asString());
        assertEquals("Odonto Sul", s.get("convenioNome").asString());
        assertEquals(8000, s.get("valorCentavos").asLong());
        assertEquals("81000065", s.get("codigoTuss").asString());
        assertEquals("2027-01-01", s.get("tabelaVigenteDesde").asString());
        assertEquals(7000, ok(chamar(HttpMethod.GET, url + "PROFILAXIA&convenioId=" + norte, recepcao, null)).get("valorCentavos").asLong());
        JsonNode fora = ok(chamar(HttpMethod.GET, url + "SELANTE", recepcao, null));
        assertEquals(sul, fora.get("convenioId").asString());
        assertTrue(fora.get("valorCentavos").isNull() && fora.get("tabelaVigenteDesde").isNull());

        Paciente misto = paciente(Paciente.TipoPaciente.MISTO, norte);
        assertEquals(7000, ok(chamar(HttpMethod.GET, "/api/procedimentos/valor-sugerido?pacienteId=" + misto.getId()
                + "&nomeProcedimento=PROFILAXIA", recepcao, null)).get("valorCentavos").asLong(), "misto usa o convênio do paciente");

        Paciente particular = paciente(Paciente.TipoPaciente.PARTICULAR, sul);
        JsonNode semConvenio = ok(chamar(HttpMethod.GET, "/api/procedimentos/valor-sugerido?pacienteId=" + particular.getId()
                + "&nomeProcedimento=PROFILAXIA", recepcao, null));
        assertTrue(semConvenio.get("convenioId").isNull() && semConvenio.get("valorCentavos").isNull());

        campo(chamar(HttpMethod.GET, url + "NADA", recepcao, null), "nomeProcedimento", "Selecione o procedimento.");
        assertEquals(404, chamar(HttpMethod.GET, "/api/procedimentos/valor-sugerido?nomeProcedimento=PROFILAXIA", recepcao, null).getStatus());
        Clinica outra = clinica();
        String deFora = mongoTemplate.save(Convenio.builder().clinicaId(outra.getId()).nome("Fora").ativo(true).build()).getId();
        assertEquals(404, chamar(HttpMethod.GET, url + "PROFILAXIA&convenioId=" + deFora, recepcao, null).getStatus());
    }

    @Test
    void revisao_CortesiaEConvenioInativoOuInexistente() throws Exception {
        ok(tabela(sul, dono, "{\"itens\":[" + item("PROFILAXIA", "8000", null) + "]}"));
        Paciente conveniado = paciente(Paciente.TipoPaciente.CONVENIO, sul);

        // Valor 0 informado é cortesia: a tabela não substitui; nulo explícito usa a tabela
        assertEquals(0.0, criarProcedimento(conveniado, ",\"valor\":0").get("valor").asDouble());
        assertEquals(80.0, criarProcedimento(conveniado, ",\"valor\":null").get("valor").asDouble());

        String antigo = criarProcedimento(conveniado, ",\"valor\":50").get("id").asString();
        Paciente misto = paciente(Paciente.TipoPaciente.MISTO, null);
        String particular = criarProcedimento(misto, ",\"valor\":50").get("id").asString();
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/convenios/" + sul, dono, null).getStatus());

        // Valor sugerido: herdado inativo vem nulo, sem erro; informado inativo vem com o nome e sem valor
        String url = "/api/procedimentos/valor-sugerido?nomeProcedimento=PROFILAXIA&pacienteId=";
        JsonNode herdado = ok(chamar(HttpMethod.GET, url + conveniado.getId(), recepcao, null));
        assertTrue(herdado.get("convenioId").isNull() && herdado.get("valorCentavos").isNull());
        JsonNode informado = ok(chamar(HttpMethod.GET, url + conveniado.getId() + "&convenioId=" + sul, recepcao, null));
        assertEquals("Odonto Sul", informado.get("convenioNome").asString());
        assertTrue(informado.get("valorCentavos").isNull());
        Paciente semCadastro = paciente(Paciente.TipoPaciente.CONVENIO, "000000000000000000000000");
        assertTrue(ok(chamar(HttpMethod.GET, url + semCadastro.getId(), recepcao, null)).get("convenioId").isNull());

        // Lançamento novo: herdado inativo segue sem convênio; informado inativo é recusado
        JsonNode novo = criarProcedimento(conveniado, ",\"valor\":30");
        assertTrue(novo.get("convenioId").isNull());
        MockHttpServletResponse recusado = chamar(HttpMethod.POST, "/api/procedimentos", dono, "{\"pacienteId\":\"" + conveniado.getId()
                + "\",\"nomeProcedimento\":\"PROFILAXIA\",\"convenioId\":\"" + sul + "\"}");
        assertEquals(400, recusado.getStatus());
        assertEquals("Convênio inativo. Selecione um convênio ativo ou reative o cadastro do convênio.", json(recusado).get("mensagem").asString());

        // Procedimento antigo continua com o convênio inativo e é editável; vínculo novo é recusado
        String base = "{\"pacienteId\":\"" + conveniado.getId() + "\",\"nomeProcedimento\":\"PROFILAXIA\",\"valor\":60";
        assertEquals(sul, ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + antigo, dono, base + "}")).get("convenioId").asString());
        assertEquals(sul, ok(chamar(HttpMethod.PUT, "/api/procedimentos/" + antigo, dono, base + ",\"convenioId\":\"" + sul + "\"}"))
                .get("convenioId").asString());
        String baseMisto = "{\"pacienteId\":\"" + misto.getId() + "\",\"nomeProcedimento\":\"PROFILAXIA\",\"valor\":50";
        assertEquals(400, chamar(HttpMethod.PUT, "/api/procedimentos/" + particular, dono, baseMisto + ",\"convenioId\":\"" + sul + "\"}").getStatus());
        assertNull(mongoTemplate.findById(particular, Procedimento.class).getConvenioId());
    }

    // ───────────── tabela particular (seção 8) ─────────────

    private static final String PARTICULAR = "/api/clinica/tabela-valores-particular";

    @Test
    void particular_TabelaDaClinica_SugestaoComOrigemECriacao() throws Exception {
        JsonNode vazia = ok(chamar(HttpMethod.GET, PARTICULAR, recepcao, null));
        assertEquals(0, vazia.get("itens").size());
        assertTrue(vazia.get("tabelaVigenteDesde").isNull());
        String corpo = "{\"tabelaVigenteDesde\":\"2027-01-01\",\"itens\":[" + item("SELANTE", "4000", null) + "," + item("PROFILAXIA", "15000", "81000065") + "]}";
        MockHttpServletResponse negado = chamar(HttpMethod.PUT, PARTICULAR, recepcao, corpo);
        assertEquals(403, negado.getStatus(), "sem TABELA_PRECOS");
        assertEquals("Sem permissão para acessar este recurso.", json(negado).get("mensagem").asString());
        campo(chamar(HttpMethod.PUT, PARTICULAR, dono, "{\"itens\":[" + item("PROFILAXIA", "0", null) + "]}"), "itens[0].valorCentavos", MSG_VALOR);
        JsonNode t = ok(chamar(HttpMethod.PUT, PARTICULAR, dono, corpo));
        assertEquals("2027-01-01", t.get("tabelaVigenteDesde").asString());
        assertEquals("PROFILAXIA", t.get("itens").get(0).get("nomeProcedimento").asString(), "na ordem do catálogo");
        assertEquals(2, ok(chamar(HttpMethod.GET, PARTICULAR, recepcao, null)).get("itens").size());

        // Outra clínica não vê nem altera esta tabela
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
        User donoOutra = usuario(outra, RoleEnum.PROPRIETARIO);
        assertEquals(0, ok(chamar(HttpMethod.GET, PARTICULAR, donoOutra, null)).get("itens").size());
        ok(chamar(HttpMethod.PUT, PARTICULAR, donoOutra, "{\"itens\":[" + item("PROFILAXIA", "1", null) + "]}"));
        assertEquals(15000, ok(chamar(HttpMethod.GET, PARTICULAR, dono, null)).get("itens").get(0).get("valorCentavos").asLong());

        // Sugestão: particular usa a tabela da clínica; misto usa o convênio, ou a particular com particular=true
        ok(tabela(sul, dono, "{\"itens\":[" + item("PROFILAXIA", "8000", null) + "]}"));
        Paciente particular = paciente(Paciente.TipoPaciente.PARTICULAR, null);
        Paciente misto = paciente(Paciente.TipoPaciente.MISTO, sul);
        String url = "/api/procedimentos/valor-sugerido?nomeProcedimento=PROFILAXIA&pacienteId=";
        JsonNode p = ok(chamar(HttpMethod.GET, url + particular.getId(), recepcao, null));
        assertEquals(15000, p.get("valorCentavos").asLong());
        assertEquals("PARTICULAR", p.get("origem").asString());
        assertEquals("2027-01-01", p.get("tabelaVigenteDesde").asString());
        assertTrue(p.get("convenioId").isNull());
        JsonNode m = ok(chamar(HttpMethod.GET, url + misto.getId(), recepcao, null));
        assertEquals(8000, m.get("valorCentavos").asLong());
        assertEquals("CONVENIO", m.get("origem").asString());
        JsonNode mp = ok(chamar(HttpMethod.GET, url + misto.getId() + "&particular=true", recepcao, null));
        assertEquals(15000, mp.get("valorCentavos").asLong());
        assertEquals("PARTICULAR", mp.get("origem").asString());
        JsonNode foraDoConvenio = ok(chamar(HttpMethod.GET, url.replace("PROFILAXIA", "SELANTE") + misto.getId(), recepcao, null));
        assertTrue(foraDoConvenio.get("valorCentavos").isNull() && foraDoConvenio.get("origem").isNull(), "com convênio não cai na particular");

        // Criação: sem valor usa a particular; zero informado vale; retrato congelado; com convênio vale a do convênio
        JsonNode criado = criarProcedimento(particular, "");
        assertEquals(150.0, criado.get("valor").asDouble());
        assertEquals(0.0, criarProcedimento(particular, ",\"valor\":0").get("valor").asDouble());
        assertEquals(150.0, criarProcedimento(misto, "").get("valor").asDouble(), "misto sem convênio no procedimento é particular");
        assertEquals(80.0, criarProcedimento(misto, ",\"convenioId\":\"" + sul + "\"").get("valor").asDouble());
        ok(chamar(HttpMethod.PUT, PARTICULAR, dono, "{\"itens\":[]}"));
        assertEquals(150.0, mongoTemplate.findById(criado.get("id").asString(), Procedimento.class).getValor());
        assertTrue(criarProcedimento(particular, "").get("valor").isNull(), "sem tabela, sem valor");
    }

    // ───────────── comissão ─────────────

    // ───────────── fatia 3: reajuste e histórico ─────────────

    private static final String MSG_PERCENTUAL = "Informe um percentual diferente de zero, entre -50% e 100%, com até 2 casas decimais.";

    private MockHttpServletResponse reajuste(String url, User quem, String corpo) throws Exception {
        return chamar(HttpMethod.POST, url + "/reajuste", quem, corpo);
    }

    @Test
    void reajusteEHistorico_DoConvenio() throws Exception {
        String url = "/api/convenios/" + sul + "/tabela-valores";
        JsonNode t = ok(tabela(sul, dono, "{\"tabelaVigenteDesde\":\"2027-01-01\",\"itens\":[" + item("PROFILAXIA", "10000", null) + ","
                + item("EXTRACAO_SIMPLES", "12345", null) + "," + item("APARELHO_METALICO", "99999", "X1") + "]}"));
        assertEquals(dono.getName(), t.get("tabelaAlteradaPor").asString());
        assertFalse(t.get("tabelaAlteradaEm").isNull());
        assertEquals(0, ok(chamar(HttpMethod.GET, url + "/historico", dono, null)).size());
        Paciente conveniado = paciente(Paciente.TipoPaciente.CONVENIO, sul);
        String lancado = criarProcedimento(conveniado, "").get("id").asString();

        for (String p : new String[] {"0", "100.01", "-50.01", "1.234", "null"}) {
            campo(reajuste(url, dono, "{\"percentual\":" + p + "}"), "percentual", MSG_PERCENTUAL);
        }
        campo(reajuste(url, dono, "{\"percentual\":5,\"especialidade\":\"XYZ\"}"), "especialidade", "Selecione a especialidade.");
        campo(reajuste(url, dono, "{\"percentual\":5,\"especialidade\":\"PERIODONTIA\"}"), "especialidade",
                "A tabela não tem procedimentos desta especialidade.");
        campo(reajuste(url, dono, "{\"percentual\":5,\"tabelaVigenteDesde\":\"01/07/2027\"}"), "tabelaVigenteDesde",
                "Data inválida. Use o formato AAAA-MM-DD.");
        String urlNorte = "/api/convenios/" + norte + "/tabela-valores";
        campo(reajuste(urlNorte, dono, "{\"percentual\":5}"), "percentual", "A tabela não tem valores para reajustar.");
        ok(tabela(norte, dono, "{\"itens\":[" + item("PROFILAXIA", "9090910", null) + "]}"));
        campo(reajuste(urlNorte, dono, "{\"percentual\":10}"), "percentual", "O reajuste deixaria algum valor acima de R$ 100.000,00.");
        ok(tabela(norte, dono, "{\"itens\":[" + item("PROFILAXIA", "9090909", null) + "]}"));
        JsonNode limite = ok(reajuste(urlNorte, dono, "{\"percentual\":10}"));
        assertEquals(10000000, valorDe(limite.get("convenio"), "PROFILAXIA"), "no limite exato passa");

        // Prévia: só a especialidade, nada gravado
        JsonNode previa = ok(reajuste(url, dono, "{\"percentual\":10,\"especialidade\":\"CIRURGIA\",\"simular\":true}"));
        assertEquals(1, previa.get("itensAlterados").asInt());
        assertEquals(13580, valorDe(previa.get("convenio"), "EXTRACAO_SIMPLES"), "12345 x 1,10 = 13579,5: metade para cima");
        assertEquals(10000, valorDe(previa.get("convenio"), "PROFILAXIA"));
        assertEquals(12345, valorDe(ok(chamar(HttpMethod.GET, "/api/convenios/" + sul, dono, null)), "EXTRACAO_SIMPLES"));

        // Reajuste com nova vigência guarda a versão anterior
        JsonNode r = ok(reajuste(url, dono, "{\"percentual\":-7.5,\"tabelaVigenteDesde\":\"2027-07-01\"}"));
        assertEquals(3, r.get("itensAlterados").asInt());
        JsonNode novo = r.get("convenio");
        assertEquals(9250, valorDe(novo, "PROFILAXIA"));
        assertEquals(11419, valorDe(novo, "EXTRACAO_SIMPLES"));
        assertEquals(92499, valorDe(novo, "APARELHO_METALICO"));
        assertEquals("X1", novo.get("tabelaValores").get(2).get("codigoTuss").asString(), "código TUSS não muda");
        assertEquals("2027-07-01", novo.get("tabelaVigenteDesde").asString());
        assertEquals(100.0, mongoTemplate.findById(lancado, Procedimento.class).getValor(), "procedimento lançado não muda");
        JsonNode hist = ok(chamar(HttpMethod.GET, url + "/historico", dono, null));
        assertEquals(1, hist.size());
        assertEquals("2027-01-01", hist.get(0).get("vigenteDesde").asString());
        assertEquals("2027-06-30", hist.get(0).get("vigenteAte").asString());
        assertEquals(3, hist.get(0).get("quantidadeItens").asInt());
        assertEquals(dono.getName(), hist.get(0).get("alteradaPor").asString());
        JsonNode detalhe = ok(chamar(HttpMethod.GET, url + "/historico/" + hist.get(0).get("id").asString(), dono, null));
        assertEquals(10000, detalhe.get("itens").get(0).get("valorCentavos").asLong());

        // Mesma data ou data anterior: correção, sem histórico
        String corpo = "{\"tabelaVigenteDesde\":\"%s\",\"itens\":[" + item("PROFILAXIA", "9300", null) + "]}";
        ok(tabela(sul, dono, corpo.formatted("2027-07-01")));
        ok(tabela(sul, dono, corpo.formatted("2027-03-01")));
        ok(reajuste(url, dono, "{\"percentual\":1}"));
        assertEquals(1, ok(chamar(HttpMethod.GET, url + "/historico", dono, null)).size());

        // Cópia com nova vigência também guarda
        ok(copiar(sul, "{\"convenioOrigemId\":\"" + norte + "\",\"modo\":\"SOBRESCREVER\",\"tabelaVigenteDesde\":\"2028-01-01\"}"));
        hist = ok(chamar(HttpMethod.GET, url + "/historico", dono, null));
        assertEquals(2, hist.size());
        assertEquals("2027-03-01", hist.get(0).get("vigenteDesde").asString(), "mais nova primeiro");
        assertEquals("2027-12-31", hist.get(0).get("vigenteAte").asString());

        // Versão de outra tabela ou inexistente: 404
        MockHttpServletResponse alheia = chamar(HttpMethod.GET, urlNorte + "/historico/" + hist.get(0).get("id").asString(), dono, null);
        assertEquals(404, alheia.getStatus());
        assertEquals("Versão da tabela não encontrada.", json(alheia).get("mensagem").asString());
        assertEquals(404, chamar(HttpMethod.GET, url + "/historico/inexistente", dono, null).getStatus());

        // Guarda só as últimas 24
        for (int i = 1; i <= 25; i++) {
            ok(tabela(sul, dono, corpo.formatted(LocalDate.of(2030, 1, 1).plusDays(i))));
        }
        hist = ok(chamar(HttpMethod.GET, url + "/historico", dono, null));
        assertEquals(24, hist.size());
        assertEquals(LocalDate.of(2030, 1, 25).toString(), hist.get(0).get("vigenteDesde").asString());
    }

    @Test
    void reajusteEHistorico_DaTabelaParticular() throws Exception {
        ok(chamar(HttpMethod.PUT, PARTICULAR, dono, "{\"tabelaVigenteDesde\":\"2027-01-01\",\"itens\":[" + item("PROFILAXIA", "15000", null) + ","
                + item("APARELHO_METALICO", "200000", null) + "]}"));
        assertEquals(403, reajuste(PARTICULAR, recepcao, "{\"percentual\":10}").getStatus(), "sem TABELA_PRECOS");
        // Administrador com TABELA_PRECOS altera a particular (não precisa ser proprietário ou sócio)
        User admin = usuario(pro, RoleEnum.ADMINISTRADOR);
        admin.setPermissoes(EnumSet.of(PermissaoEnum.TABELA_PRECOS));
        admin = userRepository.save(admin);
        MockHttpServletResponse doAdmin = reajuste(PARTICULAR, admin, "{\"percentual\":1,\"simular\":true}");
        assertEquals(200, doAdmin.getStatus(), doAdmin.getContentAsString());

        JsonNode previa = ok(reajuste(PARTICULAR, dono, "{\"percentual\":10,\"especialidade\":\"ORTODONTIA\",\"simular\":true}"));
        assertEquals(1, previa.get("itensAlterados").asInt());
        assertEquals(220000, previa.get("tabela").get("itens").get(1).get("valorCentavos").asLong());
        assertEquals(200000, ok(chamar(HttpMethod.GET, PARTICULAR, recepcao, null)).get("itens").get(1).get("valorCentavos").asLong());

        JsonNode r = ok(reajuste(PARTICULAR, dono, "{\"percentual\":10,\"tabelaVigenteDesde\":\"2027-02-01\"}"));
        assertEquals(2, r.get("itensAlterados").asInt());
        assertEquals(16500, r.get("tabela").get("itens").get(0).get("valorCentavos").asLong());
        assertEquals("2027-02-01", r.get("tabela").get("tabelaVigenteDesde").asString());
        assertEquals(dono.getName(), r.get("tabela").get("tabelaAlteradaPor").asString());

        JsonNode hist = ok(chamar(HttpMethod.GET, PARTICULAR + "/historico", recepcao, null));
        assertEquals(1, hist.size());
        assertEquals("2027-01-31", hist.get(0).get("vigenteAte").asString());
        String versao = hist.get(0).get("id").asString();
        assertEquals(15000, ok(chamar(HttpMethod.GET, PARTICULAR + "/historico/" + versao, recepcao, null)).get("itens").get(0)
                .get("valorCentavos").asLong());
        assertEquals(0, ok(chamar(HttpMethod.GET, "/api/convenios/" + sul + "/tabela-valores/historico", dono, null)).size(),
                "histórico particular não se mistura com o do convênio");

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
        User donoOutra = usuario(outra, RoleEnum.PROPRIETARIO);
        assertEquals(0, ok(chamar(HttpMethod.GET, PARTICULAR + "/historico", donoOutra, null)).size());
        assertEquals(404, chamar(HttpMethod.GET, PARTICULAR + "/historico/" + versao, donoOutra, null).getStatus());
    }

    @Test
    void comissao_ProduzidoPercentualSobreOValorDoConvenio() throws Exception {
        ok(chamar(HttpMethod.PUT, "/api/relatorios/comissoes/configuracao", dono, "{\"baseComissao\":\"PRODUZIDO\"}"));
        Dentista ana = new Dentista();
        ana.setClinicaId(pro.getId());
        ana.setNomeCompleto("Ana Lima");
        ana.setCro("CRO-" + UUID.randomUUID().toString().substring(0, 6));
        ana.setSexo(SexoEnum.FEMININO);
        ana.setAtivo(true);
        ana.setPercentualComissaoPadrao(40.0);
        ana = mongoTemplate.save(ana);
        ok(tabela(sul, dono, "{\"itens\":[" + item("PROFILAXIA", "8000", null) + "]}"));
        Paciente conveniado = paciente(Paciente.TipoPaciente.CONVENIO, sul);
        criarProcedimento(conveniado, ",\"dentistaId\":\"" + ana.getId() + "\",\"status\":\"CONCLUIDO\",\"dataRealizacao\":\"2026-11-10\"");

        JsonNode linha = ok(chamar(HttpMethod.GET, "/api/relatorios/comissoes?de=2026-11-01&ate=2026-11-30", dono, null))
                .get("dentistas").get(0);
        assertEquals(0, new BigDecimal("80").compareTo(linha.get("valorBase").decimalValue()));
        assertEquals(0, new BigDecimal("32").compareTo(linha.get("comissaoGerada").decimalValue()));
        assertEquals(NomeProcedimentoEnum.PROFILAXIA, mongoTemplate.findOne(Query.query(Criteria.where("pacienteId").is(conveniado.getId())),
                Procedimento.class).getNomeProcedimento());
    }
}
