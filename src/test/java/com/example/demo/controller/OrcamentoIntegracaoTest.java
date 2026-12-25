package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.EventoOrcamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Orcamento;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.User;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Orçamento sem efeito financeiro (docs/plano-orcamento-paciente.md, fatia 2). */
@SpringBootTest(properties = "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK)
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class OrcamentoIntegracaoTest extends AssinaturaTestBase {

    private static final String BANCO = "tmp_teste_orcamento_" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BASE = "/api/orcamentos";

    @MockitoSpyBean MongoTemplate espiao;

    @DynamicPropertySource
    static void banco(DynamicPropertyRegistry registro) {
        registro.add("spring.mongodb.uri", () -> "mongodb://localhost:27017/" + BANCO);
    }

    private final LocalDate hoje = FusoBrasil.hoje();
    private Clinica clinica;
    private User dono;
    private Paciente paciente;
    private Dentista dentista;

    @BeforeEach
    void preparar() {
        clinica = clinicaComPlano(PlanoEnum.PRO);
        clinica.setCnpj("11.222.333/0001-81");
        clinica.setTelefone("(11) 3000-0000");
        clinica = clinicaRepository.save(clinica);
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        paciente = paciente(clinica, Paciente.TipoPaciente.PARTICULAR);
        dentista = dentista(clinica);
    }

    // ───────────── documento do estabelecimento ─────────────

    private void virarPessoaFisica() {
        clinica.setCnpj(null);
        clinica.setCpf("111.444.777-35");
        clinica = clinicaRepository.save(clinica);
    }

    private JsonNode enviarRascunho(JsonNode o) throws Exception {
        return ok(chamar(HttpMethod.POST, BASE + "/" + o.get("id").asString() + "/enviar", dono,
                "{\"revisao\":" + o.get("revisao").asLong() + "}"));
    }

    private JsonNode editarRascunho(JsonNode o, String extra) throws Exception {
        String corpo = corpo(item(30000), "\"revisao\":" + o.get("revisao").asLong() + (extra.isEmpty() ? "" : "," + extra));
        return ok(chamar(HttpMethod.PUT, BASE + "/" + o.get("id").asString(), dono, corpo));
    }

    @Test
    void documentoDoEstabelecimento_VisivelComCnpjEOcultoComCpf() throws Exception {
        JsonNode juridica = rascunho();
        assertTrue(juridica.get("exibirDocumentoClinica").asBoolean());
        assertEquals("11.222.333/0001-81", enviarRascunho(juridica).get("retrato").get("clinicaDocumento").asString());

        virarPessoaFisica();
        JsonNode fisica = rascunho();
        assertFalse(fisica.get("exibirDocumentoClinica").asBoolean());
        assertTrue(enviarRascunho(fisica).get("retrato").get("clinicaDocumento").isNull());

        JsonNode escolhido = criar(corpo(item(30000), "\"exibirDocumentoClinica\":true"));
        assertEquals("111.444.777-35", enviarRascunho(escolhido).get("retrato").get("clinicaDocumento").asString());
    }

    @Test
    void documentoOcultoNaoVolta_EEnviadoNaoTrocaAEscolha() throws Exception {
        JsonNode o = criar(corpo(item(30000), "\"exibirDocumentoClinica\":false"));
        String id = o.get("id").asString();
        assertTrue(enviarRascunho(o).get("retrato").get("clinicaDocumento").isNull());
        clinica.setCnpj("99.888.777/0001-61");
        clinica = clinicaRepository.save(clinica);

        String resposta = chamar(HttpMethod.GET, BASE + "/" + id, dono, null).getContentAsString();

        assertFalse(resposta.contains("11.222.333/0001-81"));
        assertFalse(resposta.contains("99.888.777/0001-61"));
        JsonNode enviado = ok(chamar(HttpMethod.GET, BASE + "/" + id, dono, null));
        assertEquals(409, chamar(HttpMethod.PUT, BASE + "/" + id, dono, corpo(item(30000),
                "\"revisao\":" + enviado.get("revisao").asLong() + ",\"exibirDocumentoClinica\":true")).getStatus());
    }

    @Test
    void edicaoSemOCampoMantem_ENovaVersaoEDuplicarHerdam() throws Exception {
        JsonNode o = criar(corpo(item(30000), "\"exibirDocumentoClinica\":false"));
        JsonNode editado = editarRascunho(o, "");
        assertFalse(editado.get("exibirDocumentoClinica").asBoolean());
        JsonNode trocado = editarRascunho(editado, "\"exibirDocumentoClinica\":true");
        assertTrue(trocado.get("exibirDocumentoClinica").asBoolean());
        JsonNode oculto = editarRascunho(trocado, "\"exibirDocumentoClinica\":false");
        String id = enviarRascunho(oculto).get("id").asString();

        for (String rota : List.of("/duplicar", "/nova-versao")) {
            JsonNode copia = ok(chamar(HttpMethod.POST, BASE + "/" + id + rota, dono, null));
            assertFalse(copia.get("exibirDocumentoClinica").asBoolean(), rota);
        }
    }

    // ───────────── apoio ─────────────

    private Clinica clinicaComPlano(PlanoEnum plano) {
        Clinica c = clinica();
        ativa(c, plano, CicloAssinaturaEnum.MENSAL, "sub_" + c.getId(), FusoBrasil.hoje().plusDays(10));
        return c;
    }

    private Paciente paciente(Clinica c, Paciente.TipoPaciente tipo) {
        Paciente p = new Paciente();
        p.setClinicaId(c.getId());
        p.setNomeCompleto("Mariana Sigilosa");
        p.setCpf("529.982.247-25");
        p.setTelefoneCelular("(11) 98888-7777");
        p.setTipoPaciente(tipo);
        p.setAtivo(true);
        return mongoTemplate.save(p);
    }

    private Dentista dentista(Clinica c) {
        Dentista d = new Dentista();
        d.setClinicaId(c.getId());
        d.setNomeCompleto("Dra. Ana");
        d.setCro("CRO-SP 1234");
        d.setAtivo(true);
        return mongoTemplate.save(d);
    }

    private String item(long valor) {
        return item(valor, "\"dentistaId\":\"" + dentista.getId() + "\"");
    }

    private static String item(long valor, String resto) {
        return "{\"nomeProcedimento\":\"RESTAURACAO_RESINA\",\"valorCentavos\":" + valor + (resto.isEmpty() ? "" : "," + resto) + "}";
    }

    private String pagamento(int parcelas) {
        return "{\"entradaCentavos\":0,\"numeroParcelas\":" + parcelas + ",\"primeiroVencimento\":\"" + hoje.plusDays(30)
                + "\",\"formaPagamento\":\"PIX\"}";
    }

    private String corpo(String itens, String extra) {
        return "{\"pacienteId\":\"" + paciente.getId() + "\",\"itens\":[" + itens + "],\"pagamento\":" + pagamento(2)
                + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private JsonNode criar(String corpo) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, BASE, dono, corpo);
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private JsonNode rascunho() throws Exception {
        return criar(corpo(item(30000), ""));
    }

    private JsonNode ok(MockHttpServletResponse r) throws Exception {
        assertTrue(r.getStatus() == 200 || r.getStatus() == 201, r.getStatus() + " " + r.getContentAsString());
        return json(r);
    }

    private JsonNode acao(String id, String acao) throws Exception {
        return ok(tentar(id, acao));
    }

    /** O envio manda a revisão atual, como a tela que acabou de ler o orçamento. */
    private MockHttpServletResponse tentar(String id, String acao) throws Exception {
        String corpo = acao.equals("enviar") ? "{\"revisao\":" + noBanco(id).getRevisao() + "}" : null;
        return chamar(HttpMethod.POST, BASE + "/" + id + "/" + acao, dono, corpo);
    }

    private JsonNode enviado() throws Exception {
        return acao(id(rascunho()), "enviar");
    }

    private JsonNode consultar(String id) throws Exception {
        return ok(get(BASE + "/" + id, dono));
    }

    private JsonNode recusar(String id) throws Exception {
        return ok(chamar(HttpMethod.POST, BASE + "/" + id + "/recusar", dono,
                "{\"dataResposta\":\"" + hoje + "\",\"motivo\":\"PRECO\",\"anotacao\":\"achou caro\"}"));
    }

    private static String id(JsonNode o) {
        return o.get("id").asString();
    }

    private static String texto(JsonNode o, String campo) {
        JsonNode v = o.get(campo);
        return v == null || v.isNull() ? null : v.asString();
    }

    private static List<String> acoes(JsonNode o) {
        List<String> acoes = new ArrayList<>();
        o.get("acoes").forEach(a -> acoes.add(a.asString()));
        return acoes;
    }

    private Orcamento noBanco(String id) {
        return mongoTemplate.findById(id, Orcamento.class);
    }

    private void vencer(String id, LocalDate validade) {
        Orcamento o = noBanco(id);
        o.setValidade(validade);
        mongoTemplate.save(o);
    }

    private void campoRecusado(MockHttpServletResponse r, String campo) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertTrue(json(r).get("mensagem").has(campo), r.getContentAsString());
    }

    private Procedimento orcado(Paciente dono, StatusProcedimentoEnum status) {
        return mongoTemplate.save(Procedimento.builder().clinicaId(dono.getClinicaId()).pacienteId(dono.getId())
                .nomeProcedimento(NomeProcedimentoEnum.PROFILAXIA).status(status).valor(150.0).build());
    }

    // ───────────── rascunho ─────────────

    @Test
    void criaComTotaisDoServidorNumeroSequencialEValidadePadrao() throws Exception {
        JsonNode o = criar(corpo(item(30000) + "," + item(90000) + "," + item(15000),
                "\"desconto\":{\"tipo\":\"VALOR\",\"valor\":10000},\"totalCentavos\":1"));

        assertEquals(1, o.get("numero").asInt());
        assertEquals(1, o.get("versao").asInt());
        assertEquals("RASCUNHO", texto(o, "status"));
        assertEquals(135000, o.get("subtotalCentavos").asLong());
        assertEquals(125000, o.get("totalCentavos").asLong());
        assertEquals(2222, o.get("itens").get(0).get("descontoCentavos").asLong());
        assertEquals(hoje.plusDays(30).toString(), texto(o, "validade"));
        assertEquals(dono.getId(), texto(o.get("descontoPor"), "usuarioId"));
        assertEquals(List.of("EDITAR", "EXCLUIR", "ENVIAR"), acoes(o));
        assertFalse(o.has("aprovacao"));
        assertEquals(2, rascunho().get("numero").asInt());
    }

    @Test
    void rascunhoPodeFicarIncompleto_MasOEnvioExigeTudo() throws Exception {
        JsonNode vazio = criar("{\"pacienteId\":\"" + paciente.getId() + "\"}");
        assertEquals(0, vazio.get("totalCentavos").asLong());
        campoRecusado(tentar(id(vazio), "enviar"), "itens");

        JsonNode semDentista = criar(corpo(item(30000, ""), ""));
        campoRecusado(tentar(id(semDentista), "enviar"), "itens[0].dentistaId");

        String semPagamento = "{\"pacienteId\":\"" + paciente.getId() + "\",\"itens\":[" + item(30000) + "]";
        campoRecusado(tentar(id(criar(semPagamento + "}")), "enviar"), "pagamento");
        campoRecusado(tentar(id(criar(semPagamento + ",\"pagamento\":{\"numeroParcelas\":2}}")), "enviar"), "pagamento.formaPagamento");
        campoRecusado(tentar(id(criar(semPagamento + ",\"pagamento\":{\"numeroParcelas\":2,\"formaPagamento\":\"PIX\"}}")), "enviar"),
                "pagamento.primeiroVencimento");
        campoRecusado(tentar(id(criar(semPagamento + ",\"pagamento\":{\"numeroParcelas\":1,\"formaPagamento\":\"PIX\","
                + "\"entradaCentavos\":100,\"vencimentoEntrada\":\"" + hoje.plusDays(5) + "\",\"primeiroVencimento\":\""
                + hoje + "\"}}")), "enviar"), "pagamento.primeiroVencimento");
        JsonNode parcelasDemais = criar("{\"pacienteId\":\"" + paciente.getId() + "\",\"itens\":[" + item(6) + "],\"pagamento\":"
                + pagamento(4) + "}");
        campoRecusado(tentar(id(parcelasDemais), "enviar"), "pagamento.numeroParcelas");

        JsonNode valorZero = criar("{\"pacienteId\":\"" + paciente.getId() + "\",\"itens\":[" + item(0) + "]}");
        assertEquals("ENVIADO", texto(acao(id(valorZero), "enviar"), "status"), "total zero dispensa pagamento");
    }

    @Test
    void camposInvalidosNoRascunho() throws Exception {
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo("{\"valorCentavos\":1}", "")), "itens[0].nomeProcedimento");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(item(10_000_001), "")), "itens[0].valorCentavos");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(item(100, "\"dente\":\"99\""), "")), "itens[0].dente");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(item(100),
                "\"desconto\":{\"tipo\":\"VALOR\",\"valor\":101}")), "desconto.valor");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo("",
                "\"desconto\":{\"tipo\":\"PERCENTUAL\",\"valor\":10001}")), "desconto.valor");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(item(100),
                "\"previsaoInicio\":\"" + hoje.plusDays(2) + "\",\"previsaoTermino\":\"" + hoje + "\"")), "previsaoTermino");
        Clinica outra = clinicaComPlano(PlanoEnum.PRO);
        erro(chamar(HttpMethod.POST, BASE, dono, corpo(item(100, "\"dentistaId\":\"" + dentista(outra).getId() + "\""), "")),
                400, "Dentista não encontrado.");
        assertEquals(1, rascunho().get("numero").asInt(), "pedido recusado não consome número");
    }

    @Test
    void edicaoEExclusaoExigemARevisaoAtual() throws Exception {
        JsonNode o = rascunho();
        String url = BASE + "/" + id(o);
        String comRevisao = corpo(item(40000), "\"revisao\":" + o.get("revisao").asLong());

        campoRecusado(chamar(HttpMethod.PUT, url, dono, corpo(item(40000), "")), "revisao");
        JsonNode editado = ok(chamar(HttpMethod.PUT, url, dono, comRevisao));
        assertEquals(40000, editado.get("totalCentavos").asLong());
        erro(chamar(HttpMethod.PUT, url, dono, comRevisao), 409,
                "Este orçamento foi alterado por outra pessoa. Atualize a página e tente novamente.");
        assertEquals(409, chamar(HttpMethod.DELETE, url + "?revisao=" + o.get("revisao").asLong(), dono, null).getStatus());
        assertEquals(204, chamar(HttpMethod.DELETE, url + "?revisao=" + editado.get("revisao").asLong(), dono, null).getStatus());
        assertEquals(404, get(url, dono).getStatus());
    }

    @Test
    void enviadoNaoMudaECongelaORetratoSemCpfNemTelefoneDoPaciente() throws Exception {
        JsonNode o = enviado();
        String url = BASE + "/" + id(o);

        assertEquals("ENVIADO", texto(o, "status"));
        assertEquals("Mariana Sigilosa", texto(o.get("retrato"), "pacienteNome"));
        assertEquals("11.222.333/0001-81", texto(o.get("retrato"), "clinicaDocumento"));
        assertFalse(o.toString().contains("529.982"));
        assertFalse(o.toString().contains("98888-7777"));
        assertEquals("Dra. Ana", texto(o.get("itens").get(0), "dentistaNome"));
        assertEquals("Restauração em Resina", texto(o.get("itens").get(0), "procedimentoRotulo"));

        erro(chamar(HttpMethod.PUT, url, dono, corpo(item(1), "\"revisao\":" + o.get("revisao").asLong())), 409,
                "Este orçamento já foi enviado. Crie uma nova versão para alterá-lo.");
        assertEquals(409, chamar(HttpMethod.DELETE, url + "?revisao=" + o.get("revisao").asLong(), dono, null).getStatus());
        assertEquals(409, tentar(id(o), "enviar").getStatus());

        dentista.setNomeCompleto("Outro nome");
        mongoTemplate.save(dentista);
        assertEquals("Dra. Ana", texto(consultar(id(o)).get("itens").get(0), "dentistaNome"));
    }

    @Test
    void envioComESemPrevisoes() throws Exception {
        assertNull(texto(enviado(), "previsaoInicio"));

        JsonNode com = criar(corpo(item(100), "\"previsaoTermino\":\"" + hoje.plusDays(9) + "\""));
        assertEquals(hoje.plusDays(9).toString(), texto(acao(id(com), "enviar"), "previsaoTermino"));
    }

    @Test
    void pacienteDeConvenioSoRecebeItensDeConvenioNoEnvio() throws Exception {
        paciente = paciente(clinica, Paciente.TipoPaciente.CONVENIO);
        Convenio convenio = new Convenio();
        convenio.setClinicaId(clinica.getId());
        convenio.setNome("Plano Bom");
        convenio.setAtivo(true);
        convenio = mongoTemplate.save(convenio);

        campoRecusado(tentar(id(rascunho()), "enviar"), "itens[0].convenioId");

        JsonNode o = criar("{\"pacienteId\":\"" + paciente.getId() + "\",\"itens\":[" + item(30000,
                "\"dentistaId\":\"" + dentista.getId() + "\",\"convenioId\":\"" + convenio.getId() + "\"") + "]}");
        JsonNode enviado = acao(id(o), "enviar");
        assertEquals(0, enviado.get("totalCentavos").asLong());
        assertEquals(30000, enviado.get("totalConvenioCentavos").asLong());
        assertEquals("Plano Bom", texto(enviado.get("itens").get(0), "convenioNome"));
    }

    @Test
    void ultimoDiaDaValidadeAindaVale_EDepoisVence() throws Exception {
        String id = id(enviado());
        vencer(id, hoje);
        assertEquals("ENVIADO", texto(consultar(id), "situacao"));
        assertEquals(200, tentar(id, "envios-whatsapp").getStatus());

        vencer(id, hoje.minusDays(1));
        JsonNode vencido = consultar(id);
        assertEquals("VENCIDO", texto(vencido, "situacao"));
        assertEquals("ENVIADO", texto(vencido, "status"));
        assertEquals(List.of("APROVAR", "RECUSAR", "DUPLICAR"), acoes(vencido));
        assertEquals(409, tentar(id, "nova-versao").getStatus());
        assertTrue(tentar(id, "envios-whatsapp").getContentAsString().contains("Duplique o orçamento"));
        assertEquals("RECUSADO", texto(recusar(id), "status"), "vencido pode ser recusado");

        campoRecusado(tentar(id(criar(corpo(item(100), "\"validade\":\"" + hoje.minusDays(1) + "\""))), "enviar"), "validade");
    }

    // ───────────── versões ─────────────

    @Test
    void novaVersao_SoSubstituiAAnteriorQuandoEEnviada() throws Exception {
        JsonNode v1 = acao(id(criar(corpo(item(30000), "\"desconto\":{\"tipo\":\"PERCENTUAL\",\"valor\":500}"))), "enviar");
        User socio = usuario(clinica, RoleEnum.SOCIO);

        JsonNode v2 = acao(id(v1), "nova-versao");

        assertEquals(v1.get("numero").asInt(), v2.get("numero").asInt());
        assertEquals(2, v2.get("versao").asInt());
        assertEquals("RASCUNHO", texto(v2, "status"));
        assertEquals("ENVIADO", texto(consultar(id(v1)), "status"));
        assertEquals(id(v2), id(acao(id(v1), "nova-versao")), "um rascunho por vez");

        String semMudarODesconto = corpo(item(50000), "\"desconto\":{\"tipo\":\"PERCENTUAL\",\"valor\":500},\"revisao\":"
                + v2.get("revisao").asLong());
        JsonNode editado = ok(chamar(HttpMethod.PUT, BASE + "/" + id(v2), socio, semMudarODesconto));
        assertEquals(dono.getId(), texto(editado.get("descontoPor"), "usuarioId"), "mesmo desconto, mesmo autor");
        String mudando = corpo(item(50000), "\"desconto\":{\"tipo\":\"PERCENTUAL\",\"valor\":700},\"revisao\":"
                + editado.get("revisao").asLong());
        editado = ok(chamar(HttpMethod.PUT, BASE + "/" + id(v2), socio, mudando));
        assertEquals(socio.getId(), texto(editado.get("descontoPor"), "usuarioId"));

        JsonNode enviada = acao(id(v2), "enviar");
        JsonNode anterior = consultar(id(v1));
        assertEquals("SUBSTITUIDO", texto(anterior, "status"));
        assertEquals(id(enviada), texto(anterior, "sucessorId"));
        JsonNode envio = enviada.get("historico").get(enviada.get("historico").size() - 1);
        assertEquals("ENVIADO", texto(envio, "evento"));
        assertEquals(700, envio.get("descontoValor").asLong());
        assertEquals(socio.getId(), texto(envio.get("descontoPor"), "usuarioId"));
    }

    @Test
    void anteriorVencidaTambemViraSubstituida() throws Exception {
        String v1 = id(enviado());
        String v2 = id(acao(v1, "nova-versao"));
        vencer(v1, hoje.minusDays(1));

        acao(v2, "enviar");

        assertEquals(StatusOrcamentoEnum.SUBSTITUIDO, noBanco(v1).getStatus());
    }

    @Test
    void anteriorRecusadaContinuaRecusadaComOMotivo_ENaoReabre() throws Exception {
        String v1 = id(enviado());
        String v2 = id(acao(v1, "nova-versao"));
        recusar(v1);

        acao(v2, "enviar");

        JsonNode anterior = consultar(v1);
        assertEquals("RECUSADO", texto(anterior, "status"));
        assertEquals("PRECO", texto(anterior.get("resposta"), "motivo"));
        assertEquals("achou caro", texto(anterior.get("resposta"), "anotacao"));
        assertEquals(hoje.toString(), texto(anterior.get("resposta"), "data"));
        assertEquals(v2, texto(anterior, "sucessorId"));
        assertEquals(List.of("DUPLICAR"), acoes(anterior));
        assertEquals(409, tentar(v1, "reabrir").getStatus());
    }

    @Test
    void anteriorAprovadaOuComOutroSucessor_ORascunhoSoPodeSerExcluido() throws Exception {
        for (StatusOrcamentoEnum status : List.of(StatusOrcamentoEnum.APROVADO, StatusOrcamentoEnum.APROVADO_PARCIAL,
                StatusOrcamentoEnum.APROVANDO, StatusOrcamentoEnum.DESFAZENDO)) {
            String v1 = id(enviado());
            String v2 = id(acao(v1, "nova-versao"));
            Orcamento o = noBanco(v1);
            o.setStatus(status);
            mongoTemplate.save(o);

            assertEquals(409, tentar(v2, "enviar").getStatus(), status.name());
            assertEquals(StatusOrcamentoEnum.RASCUNHO, noBanco(v2).getStatus());
            assertNull(noBanco(v1).getSucessorId());
            assertEquals(204, chamar(HttpMethod.DELETE, BASE + "/" + v2 + "?revisao=" + noBanco(v2).getRevisao(), dono, null)
                    .getStatus());
            assertEquals(status, noBanco(v1).getStatus(), "excluir o rascunho não mexe na anterior");
        }

        String v1 = id(enviado());
        String v2 = id(acao(v1, "nova-versao"));
        String copia = id(acao(v1, "duplicar"));
        acao(copia, "enviar");
        assertEquals(409, tentar(v2, "enviar").getStatus(), "cópia já enviada");
        assertEquals(copia, noBanco(v1).getSucessorId());
    }

    @Test
    void novaVersaoRecusadaComCopiaJaEnviada() throws Exception {
        String v1 = id(enviado());
        String copia = id(acao(v1, "duplicar"));
        acao(copia, "enviar");

        assertEquals(409, tentar(v1, "nova-versao").getStatus());
        assertFalse(acoes(consultar(v1)).contains("NOVA_VERSAO"));
        assertEquals("ENVIADO", texto(consultar(v1), "status"), "o original da cópia não muda de situação");
    }

    @Test
    void envioInterrompido_ReenviarConclui_EExcluirDevolveAAnterior() throws Exception {
        for (boolean reenviar : new boolean[] {true, false}) {
            String v1 = id(enviado());
            String v2 = id(acao(v1, "nova-versao"));
            // Queda entre marcar a anterior e enviar o rascunho
            Orcamento anterior = noBanco(v1);
            anterior.setStatus(StatusOrcamentoEnum.SUBSTITUIDO);
            anterior.setSucessorId(v2);
            mongoTemplate.save(anterior);

            if (reenviar) {
                assertEquals("ENVIADO", texto(acao(v2, "enviar"), "status"));
                assertEquals(StatusOrcamentoEnum.SUBSTITUIDO, noBanco(v1).getStatus());
            } else {
                assertEquals(204, chamar(HttpMethod.DELETE, BASE + "/" + v2 + "?revisao=" + noBanco(v2).getRevisao(), dono, null)
                        .getStatus());
                assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(v1).getStatus());
                assertNull(noBanco(v1).getSucessorId());
            }
        }
    }

    @Test
    void doisPedidosDeNovaVersaoAoMesmoTempo_GeramUmSoRascunho() throws Exception {
        String v1 = id(enviado());
        var executor = Executors.newFixedThreadPool(4);
        try {
            var largada = new CountDownLatch(1);
            Callable<String> pedido = () -> {
                largada.await();
                return id(acao(v1, "nova-versao"));
            };
            var pedidos = List.of(executor.submit(pedido), executor.submit(pedido), executor.submit(pedido), executor.submit(pedido));
            largada.countDown();
            String primeiro = pedidos.get(0).get();
            for (var p : pedidos) {
                assertEquals(primeiro, p.get());
            }
        } finally {
            executor.shutdownNow();
        }
        assertEquals(2, ok(get(BASE + "?pacienteId=" + paciente.getId(), dono)).size());
    }

    // ───────────── cópia ─────────────

    @Test
    void duplicar_NovoNumero_DatasPassadasEmBranco_DescontoDeQuemDuplicou() throws Exception {
        Procedimento origem = orcado(paciente, StatusProcedimentoEnum.ORCADO);
        String itemComOrigem = item(30000, "\"dentistaId\":\"" + dentista.getId() + "\",\"procedimentoOrigemId\":\""
                + origem.getId() + "\"");
        JsonNode original = acao(id(criar(corpo(itemComOrigem, "\"desconto\":{\"tipo\":\"VALOR\",\"valor\":100},"
                + "\"observacoes\":\"Texto\",\"previsaoInicio\":\"" + hoje.plusDays(1) + "\""))), "enviar");
        Orcamento o = noBanco(id(original));
        o.getPagamento().setPrimeiroVencimento(hoje.minusDays(1));
        o.setPrevisaoInicio(hoje.minusDays(1));
        mongoTemplate.save(o);
        origem.setStatus(StatusProcedimentoEnum.AGENDADO);
        mongoTemplate.save(origem);
        User socio = usuario(clinica, RoleEnum.SOCIO);

        JsonNode copia = ok(chamar(HttpMethod.POST, BASE + "/" + id(original) + "/duplicar", socio,
                "{\"somenteNaoAprovados\":true}"));

        assertEquals(original.get("numero").asInt() + 1, copia.get("numero").asInt());
        assertEquals(1, copia.get("versao").asInt());
        assertEquals(id(original), texto(copia, "origemId"));
        assertEquals("Texto", texto(copia, "observacoes"));
        assertEquals(29900, copia.get("totalCentavos").asLong());
        assertNull(texto(copia.get("pagamento"), "primeiroVencimento"));
        assertNull(texto(copia, "previsaoInicio"));
        assertEquals(hoje.plusDays(30).toString(), texto(copia, "validade"));
        assertNull(texto(copia.get("itens").get(0), "procedimentoOrigemId"), "o Orçado não está mais disponível");
        assertNull(texto(copia.get("itens").get(0), "dentistaNome"));
        assertEquals(socio.getId(), texto(copia.get("descontoPor"), "usuarioId"));
        assertNull(noBanco(id(original)).getSucessorId(), "só o envio da cópia marca o original");
    }

    @Test
    void envioDaCopia_MarcaOSucessorSemMudarASituacao_EMantemOQueJaExistia() throws Exception {
        String original = id(enviado());
        recusar(original);
        String primeira = id(acao(original, "duplicar"));
        String segunda = id(acao(original, "duplicar"));

        acao(primeira, "enviar");
        acao(segunda, "enviar");

        assertEquals(StatusOrcamentoEnum.RECUSADO, noBanco(original).getStatus());
        assertEquals(primeira, noBanco(original).getSucessorId());
        assertEquals(409, tentar(id(acao(segunda, "duplicar")), "reabrir").getStatus());
    }

    // ───────────── recusa ─────────────

    @Test
    void recusaExigeDataEntreOEnvioEHoje_EReabrirCorrige() throws Exception {
        String id = id(enviado());
        for (LocalDate data : new LocalDate[] {hoje.minusDays(1), hoje.plusDays(1)}) {
            campoRecusado(chamar(HttpMethod.POST, BASE + "/" + id + "/recusar", dono, "{\"dataResposta\":\"" + data + "\"}"),
                    "dataResposta");
        }
        campoRecusado(chamar(HttpMethod.POST, BASE + "/" + id + "/recusar", dono, "{}"), "dataResposta");
        assertEquals(409, tentar(id, "reabrir").getStatus());

        recusar(id);
        assertEquals(409, tentar(id, "enviar").getStatus());
        JsonNode reaberto = acao(id, "reabrir");

        assertEquals("ENVIADO", texto(reaberto, "status"));
        assertNull(texto(reaberto, "resposta"));
        assertEquals(0, mongoTemplate.findAll(ContaReceber.class).stream()
                .filter(c -> clinica.getId().equals(c.getClinicaId())).count(), "nada no financeiro");
    }

    // ───────────── procedimentos "Orçado" ─────────────

    @Test
    void procedimentosDisponiveisEValidacaoDaOrigem() throws Exception {
        Procedimento livre = orcado(paciente, StatusProcedimentoEnum.ORCADO);
        Procedimento comConta = orcado(paciente, StatusProcedimentoEnum.ORCADO);
        mongoTemplate.save(ContaReceber.builder().clinicaId(clinica.getId()).procedimentoId(comConta.getId()).build());
        Procedimento agendado = orcado(paciente, StatusProcedimentoEnum.AGENDADO);
        Procedimento deOutroPaciente = orcado(paciente(clinica, Paciente.TipoPaciente.PARTICULAR), StatusProcedimentoEnum.ORCADO);
        Procedimento jaEmOrcamento = orcado(paciente, StatusProcedimentoEnum.ORCADO);
        mongoTemplate.updateFirst(Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("id").is(jaEmOrcamento.getId())),
                new org.springframework.data.mongodb.core.query.Update().set("orcamentoId", "outro"), Procedimento.class);

        JsonNode disponiveis = ok(get(BASE + "/procedimentos-disponiveis?pacienteId=" + paciente.getId(), dono));
        assertEquals(1, disponiveis.size(), disponiveis.toString());
        assertEquals(livre.getId(), texto(disponiveis.get(0), "id"));
        assertEquals(15000, disponiveis.get(0).get("valorCentavos").asLong());

        for (Procedimento p : List.of(comConta, agendado, deOutroPaciente, jaEmOrcamento)) {
            campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(item(100, "\"procedimentoOrigemId\":\"" + p.getId() + "\""), "")),
                    "itens[0].procedimentoOrigemId");
        }
        String doisIguais = item(100, "\"procedimentoOrigemId\":\"" + livre.getId() + "\"");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(doisIguais + "," + doisIguais, "")),
                "itens[1].procedimentoOrigemId");
        criar(corpo(doisIguais, ""));
    }

    // ───────────── acesso ─────────────

    @Test
    void outraClinicaRecebe404EmTudo() throws Exception {
        String rascunho = id(rascunho());
        String enviado = id(enviado());
        Clinica outra = clinicaComPlano(PlanoEnum.PRO);
        User intruso = usuario(outra, RoleEnum.PROPRIETARIO);

        for (String url : new String[] {"/" + rascunho, "/" + enviado}) {
            erro(get(BASE + url, intruso), 404, "Orçamento não encontrado.");
        }
        for (String acao : new String[] {"enviar", "envios-whatsapp", "nova-versao", "duplicar", "reabrir"}) {
            assertEquals(404, chamar(HttpMethod.POST, BASE + "/" + enviado + "/" + acao, intruso, null).getStatus(), acao);
        }
        assertEquals(404, chamar(HttpMethod.POST, BASE + "/" + enviado + "/recusar", intruso,
                "{\"dataResposta\":\"" + hoje + "\"}").getStatus());
        assertEquals(404, chamar(HttpMethod.PUT, BASE + "/" + rascunho, intruso, corpo(item(1), "\"revisao\":0")).getStatus());
        assertEquals(404, chamar(HttpMethod.DELETE, BASE + "/" + rascunho + "?revisao=0", intruso, null).getStatus());
        erro(get(BASE + "?pacienteId=" + paciente.getId(), intruso), 404, "Paciente não encontrado.");
        erro(get(BASE + "/procedimentos-disponiveis?pacienteId=" + paciente.getId(), intruso), 404, "Paciente não encontrado.");
        erro(chamar(HttpMethod.POST, BASE, intruso, corpo(item(1, ""), "")), 404, "Paciente não encontrado.");
        assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(enviado).getStatus());
    }

    @Test
    void recepcaoSoAcessaQuandoAPermissaoELiberada_EOPlanoStartEstaLiberado() throws Exception {
        clinica = clinicaComPlano(PlanoEnum.START);
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        paciente = paciente(clinica, Paciente.TipoPaciente.PARTICULAR);
        dentista = dentista(clinica);
        String id = id(enviado());

        User recepcao = usuario(clinica, RoleEnum.RECEPCIONISTA);
        recepcao.setPermissoes(null);
        recepcao = userRepository.save(recepcao);
        assertEquals(403, get(BASE + "/" + id, recepcao).getStatus());
        assertEquals(403, get(BASE + "?pacienteId=" + paciente.getId(), recepcao).getStatus());

        recepcao.setPermissoes(EnumSet.of(PermissaoEnum.PROCEDIMENTOS));
        recepcao = userRepository.save(recepcao);
        assertEquals(200, get(BASE + "/" + id, recepcao).getStatus());
    }

    // ───────────── configuração ─────────────

    @Test
    void configuracaoDaValidade_SoProprietarioOuSocioAltera() throws Exception {
        String url = BASE + "/configuracao";
        assertEquals(30, ok(get(url, dono)).get("validadeDias").asInt());
        User dentistaLogado = usuario(clinica, RoleEnum.DENTISTA);
        assertEquals(403, chamar(HttpMethod.PUT, url, dentistaLogado, "{\"validadeDias\":10}").getStatus());
        campoRecusado(chamar(HttpMethod.PUT, url, dono, "{\"validadeDias\":0}"), "validadeDias");
        campoRecusado(chamar(HttpMethod.PUT, url, dono, "{\"validadeDias\":366}"), "validadeDias");

        JsonNode c = ok(chamar(HttpMethod.PUT, url, dono, "{\"validadeDias\":10,\"observacaoPadrao\":\"Sujeito a avaliação\"}"));
        assertEquals("Sujeito a avaliação", texto(c, "observacaoPadrao"));
        assertEquals(hoje.plusDays(10).toString(), texto(rascunho(), "validade"));
        assertEquals("11.222.333/0001-81", clinicaRepository.findById(clinica.getId()).orElseThrow().getCnpj(),
                "o resto da clínica não muda");
    }
    // ───────────── revisão da fatia 2 ─────────────

    /** Simula a edição do rascunho no intervalo entre marcar a anterior e gravar o envio. */
    private void editarNoInstanteDoEnvio(String rascunhoId) {
        var ja = new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(chamada -> {
            Object resultado = chamada.callRealMethod();
            if (ja.compareAndSet(false, true)) {
                Orcamento o = noBanco(rascunhoId);
                o.setObservacoes("editado agora");
                mongoTemplate.save(o);
            }
            return resultado;
        }).when(espiao).updateFirst(any(Query.class), any(UpdateDefinition.class), eq(Orcamento.class));
    }

    @Test
    void envioRecusadoPorEdicaoSimultanea_NaoDeixaOOriginalSubstituido() throws Exception {
        for (boolean versao : new boolean[] {true, false}) {
            String original = id(enviado());
            String rascunho = id(acao(original, versao ? "nova-versao" : "duplicar"));
            editarNoInstanteDoEnvio(rascunho);

            assertEquals(409, tentar(rascunho, "enviar").getStatus());

            reset(espiao);
            assertEquals(StatusOrcamentoEnum.RASCUNHO, noBanco(rascunho).getStatus());
            assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(original).getStatus());
            assertNull(noBanco(original).getSucessorId());
            if (versao) {
                List<Orcamento.Evento> historico = noBanco(original).getHistorico();
                assertEquals(EventoOrcamentoEnum.SUBSTITUICAO_DESFEITA, historico.get(historico.size() - 1).getEvento());
            }
            assertEquals("ENVIADO", texto(acao(rascunho, "enviar"), "status"), "depois envia normalmente");
        }
    }

    private List<Integer> aoMesmoTempo(Callable<MockHttpServletResponse> um, Callable<MockHttpServletResponse> outro)
            throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        try {
            var largada = new CountDownLatch(1);
            var futuros = java.util.stream.Stream.of(um, outro).map(c -> executor.submit(() -> {
                largada.await();
                return c.call().getStatus();
            })).toList();
            largada.countDown();
            return List.of(futuros.get(0).get(), futuros.get(1).get());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void envioSimultaneoAEdicaoAExclusaoEAOutroEnvio_ALigacaoFicaCoerente() throws Exception {
        for (int volta = 0; volta < 30; volta++) {
            String v1 = id(enviado());
            String v2 = id(acao(v1, "nova-versao"));
            long revisao = noBanco(v2).getRevisao();
            String url = BASE + "/" + v2;
            Callable<MockHttpServletResponse> envio = () -> chamar(HttpMethod.POST, url + "/enviar", dono,
                    "{\"revisao\":" + revisao + "}");
            Callable<MockHttpServletResponse> outro = switch (volta % 3) {
                case 0 -> () -> chamar(HttpMethod.PUT, url, dono, corpo(item(100), "\"revisao\":" + revisao));
                case 1 -> () -> chamar(HttpMethod.DELETE, url + "?revisao=" + revisao, dono, null);
                default -> envio;
            };

            List<Integer> status = aoMesmoTempo(envio, outro);

            Orcamento anterior = noBanco(v1);
            Orcamento nova = noBanco(v2);
            String caso = "volta " + volta + " " + status;
            assertTrue(status.stream().allMatch(s -> s < 500), caso);
            if (nova != null && nova.getStatus() == StatusOrcamentoEnum.ENVIADO) {
                assertEquals(StatusOrcamentoEnum.SUBSTITUIDO, anterior.getStatus(), caso);
                assertEquals(v2, anterior.getSucessorId(), caso);
            } else {
                assertEquals(StatusOrcamentoEnum.ENVIADO, anterior.getStatus(), caso);
                assertNull(anterior.getSucessorId(), caso);
            }
        }
    }

    @Test
    void numeracaoSimultaneaNaoRepeteNumero() throws Exception {
        var executor = Executors.newFixedThreadPool(8);
        try {
            var pedidos = java.util.stream.IntStream.range(0, 16)
                    .mapToObj(i -> executor.submit(() -> rascunho().get("numero").asInt())).toList();
            var numeros = new java.util.HashSet<Integer>();
            for (var p : pedidos) {
                numeros.add(p.get());
            }
            assertEquals(16, numeros.size());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void envioExigeARevisaoAtual() throws Exception {
        String id = id(rascunho());
        campoRecusado(chamar(HttpMethod.POST, BASE + "/" + id + "/enviar", dono, null), "revisao");
        campoRecusado(chamar(HttpMethod.POST, BASE + "/" + id + "/enviar", dono, "{}"), "revisao");
        long vista = noBanco(id).getRevisao();
        ok(chamar(HttpMethod.PUT, BASE + "/" + id, dono, corpo(item(99900), "\"revisao\":" + vista)));

        erro(chamar(HttpMethod.POST, BASE + "/" + id + "/enviar", dono, "{\"revisao\":" + vista + "}"), 409,
                "Este orçamento foi alterado por outra pessoa. Atualize a página e tente novamente.");
        assertEquals(StatusOrcamentoEnum.RASCUNHO, noBanco(id).getStatus());
    }

    @Test
    void pacienteInativo_LeituraSemAcoesEGravacao404() throws Exception {
        String rascunho = id(rascunho());
        String enviado = id(enviado());
        paciente.setAtivo(false);
        mongoTemplate.save(paciente);

        assertEquals(2, ok(get(BASE + "?pacienteId=" + paciente.getId(), dono)).size());
        for (String id : new String[] {rascunho, enviado}) {
            assertEquals(List.of(), acoes(consultar(id)));
        }
        assertEquals(200, get(BASE + "/procedimentos-disponiveis?pacienteId=" + paciente.getId(), dono).getStatus());
        for (String acao : new String[] {"enviar", "envios-whatsapp", "nova-versao", "duplicar", "reabrir"}) {
            erro(tentar(enviado, acao), 404, "Paciente não encontrado.");
        }
        erro(chamar(HttpMethod.POST, BASE + "/" + enviado + "/recusar", dono, "{\"dataResposta\":\"" + hoje + "\"}"), 404,
                "Paciente não encontrado.");
        erro(chamar(HttpMethod.PUT, BASE + "/" + rascunho, dono, corpo(item(1), "\"revisao\":0")), 404,
                "Paciente não encontrado.");
        erro(chamar(HttpMethod.DELETE, BASE + "/" + rascunho + "?revisao=0", dono, null), 404, "Paciente não encontrado.");
        erro(chamar(HttpMethod.POST, BASE, dono, corpo(item(1), "")), 404, "Paciente não encontrado.");
    }

    @Test
    void envioConfereOrigemEVencimentosPassados() throws Exception {
        Procedimento origem = orcado(paciente, StatusProcedimentoEnum.ORCADO);
        String id = id(criar(corpo(item(100, "\"dentistaId\":\"" + dentista.getId() + "\",\"dente\":\"36\","
                + "\"procedimentoOrigemId\":\"" + origem.getId() + "\""), "")));
        mongoTemplate.save(ContaReceber.builder().clinicaId(clinica.getId()).procedimentoId(origem.getId()).build());

        erro(tentar(id, "enviar"), 409, "O procedimento Restauração em Resina, dente 36, foi alterado ou já tem conta a "
                + "receber. Crie uma nova versão.");

        String base = "{\"pacienteId\":\"" + paciente.getId() + "\",\"itens\":[" + item(30000) + "],\"pagamento\":"
                + "{\"numeroParcelas\":1,\"formaPagamento\":\"PIX\",";
        campoRecusado(tentar(id(criar(base + "\"primeiroVencimento\":\"" + hoje.minusDays(1) + "\"}}")), "enviar"),
                "pagamento.primeiroVencimento");
        campoRecusado(tentar(id(criar(base + "\"entradaCentavos\":100,\"vencimentoEntrada\":\"" + hoje.minusDays(1)
                + "\",\"primeiroVencimento\":\"" + hoje + "\"}}")), "enviar"), "pagamento.vencimentoEntrada");
        assertEquals("ENVIADO", texto(acao(id(criar(base + "\"primeiroVencimento\":\"" + hoje + "\"}}")), "enviar"), "status"));
    }

    @Test
    void whatsappBloqueadoQuandoHaSucessor() throws Exception {
        String original = id(enviado());
        assertTrue(acoes(consultar(original)).contains("ENVIAR_WHATSAPP"));
        acao(id(acao(original, "duplicar")), "enviar");

        assertEquals(409, tentar(original, "envios-whatsapp").getStatus());
        assertFalse(acoes(consultar(original)).contains("ENVIAR_WHATSAPP"));
    }

    /** Excluir um rascunho ligado a um original já respondido não sobrescreve a situação dele. */
    @Test
    void desfazerALigacaoNaoSobrescreveARecusa() throws Exception {
        String v1 = id(enviado());
        String v2 = id(acao(v1, "nova-versao"));
        recusar(v1);
        Orcamento anterior = noBanco(v1);
        anterior.setSucessorId(v2);
        mongoTemplate.save(anterior);

        assertEquals(204, chamar(HttpMethod.DELETE, BASE + "/" + v2 + "?revisao=" + noBanco(v2).getRevisao(), dono, null)
                .getStatus());

        assertEquals(StatusOrcamentoEnum.RECUSADO, noBanco(v1).getStatus());
        assertNull(noBanco(v1).getSucessorId());
    }

    @Test
    void copiaDosNaoAprovados_LevaSoODescontoQueCabiaAEles() throws Exception {
        String id = id(acao(id(criar(corpo(item(30000) + "," + item(90000) + "," + item(15000),
                "\"desconto\":{\"tipo\":\"VALOR\",\"valor\":10000}"))), "enviar"));
        Orcamento o = noBanco(id);
        o.setStatus(StatusOrcamentoEnum.APROVADO_PARCIAL);
        o.getItens().get(1).setAprovado(true);
        mongoTemplate.save(o);

        JsonNode copia = ok(chamar(HttpMethod.POST, BASE + "/" + id + "/duplicar", dono, "{\"somenteNaoAprovados\":true}"));

        assertEquals(3333, copia.get("desconto").get("valor").asLong());
        assertEquals(45000 - 3333, copia.get("totalCentavos").asLong());
    }

    @Test
    void sucedidoPorCopia_NaoAceitaRecusaNemWhatsapp() throws Exception {
        String original = id(enviado());
        acao(id(acao(original, "duplicar")), "enviar");

        assertEquals(List.of("DUPLICAR"), acoes(consultar(original)));
        erro(chamar(HttpMethod.POST, BASE + "/" + original + "/recusar", dono, "{\"dataResposta\":\"" + hoje + "\"}"), 409,
                "Já existe um orçamento enviado no lugar deste.");
        assertEquals(StatusOrcamentoEnum.ENVIADO, noBanco(original).getStatus());
    }

    @Test
    void copiaDeAprovadoEmParte_MarcaSucessorSemMudarASituacao() throws Exception {
        String original = id(acao(id(criar(corpo(item(30000) + "," + item(100), ""))), "enviar"));
        Orcamento o = noBanco(original);
        o.setStatus(StatusOrcamentoEnum.APROVADO_PARCIAL);
        o.getItens().get(0).setAprovado(true);
        mongoTemplate.save(o);
        String copia = id(ok(chamar(HttpMethod.POST, BASE + "/" + original + "/duplicar", dono,
                "{\"somenteNaoAprovados\":true}")));

        assertEquals("ENVIADO", texto(acao(copia, "enviar"), "status"));

        assertEquals(copia, noBanco(original).getSucessorId());
        assertEquals(StatusOrcamentoEnum.APROVADO_PARCIAL, noBanco(original).getStatus());
    }

    @Test
    void pagamentoForaDaFaixaERecusadoNoRascunho_EComTotalZeroNaoECongelado() throws Exception {
        String base = "{\"pacienteId\":\"" + paciente.getId() + "\",\"itens\":[" + item(0) + "],\"pagamento\":";
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, base + "{\"entradaCentavos\":-5000}}"), "pagamento.entradaCentavos");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, base + "{\"entradaCentavos\":500000001}}"),
                "pagamento.entradaCentavos");
        for (int parcelas : new int[] {-3, 0, 61}) {
            campoRecusado(chamar(HttpMethod.POST, BASE, dono, base + "{\"numeroParcelas\":" + parcelas + "}}"),
                    "pagamento.numeroParcelas");
        }
        JsonNode o = criar(base + "{\"numeroParcelas\":3,\"formaPagamento\":\"PIX\"}}");

        JsonNode enviado = acao(id(o), "enviar");

        assertTrue(enviado.get("pagamento").isNull());
        assertNull(noBanco(id(o)).getPagamento());
    }

    @Test
    void convenioInativadoDepoisDoRascunho_BloqueiaOEnvioDeQualquerPaciente() throws Exception {
        paciente = paciente(clinica, Paciente.TipoPaciente.MISTO);
        Convenio convenio = new Convenio();
        convenio.setClinicaId(clinica.getId());
        convenio.setNome("Plano Bom");
        convenio.setAtivo(true);
        convenio = mongoTemplate.save(convenio);
        String id = id(criar(corpo(item(30000, "\"dentistaId\":\"" + dentista.getId() + "\",\"convenioId\":\""
                + convenio.getId() + "\""), "")));
        convenio.setAtivo(false);
        mongoTemplate.save(convenio);

        campoRecusado(tentar(id, "enviar"), "itens[0].convenioId");
    }

    @Test
    void autorDoDescontoVemSempreDoServidor_ESaiComODesconto() throws Exception {
        JsonNode o = criar(corpo(item(30000), "\"desconto\":{\"tipo\":\"VALOR\",\"valor\":100},"
                + "\"descontoPor\":{\"usuarioId\":\"forjado\",\"nome\":\"Forjado\"}"));
        assertEquals(dono.getId(), texto(o.get("descontoPor"), "usuarioId"));

        JsonNode semDesconto = ok(chamar(HttpMethod.PUT, BASE + "/" + id(o), dono,
                corpo(item(30000), "\"revisao\":" + o.get("revisao").asLong())));

        assertTrue(semDesconto.get("descontoPor").isNull());
    }

    @Test
    void doisRascunhosEDoisEnviosSimultaneos() throws Exception {
        String corpo = corpo(item(100), "");
        Callable<MockHttpServletResponse> criacao = () -> chamar(HttpMethod.POST, BASE, dono, corpo);
        assertEquals(List.of(201, 201), aoMesmoTempo(criacao, criacao));
        assertEquals(List.of(1, 2), mongoTemplate.find(Query.query(org.springframework.data.mongodb.core.query.Criteria
                        .where("clinicaId").is(clinica.getId())), Orcamento.class).stream().map(Orcamento::getNumero).sorted().toList());

        String id = id(rascunho());
        String pedido = "{\"revisao\":" + noBanco(id).getRevisao() + "}";
        Callable<MockHttpServletResponse> envio = () -> chamar(HttpMethod.POST, BASE + "/" + id + "/enviar", dono, pedido);
        assertEquals(List.of(200, 409), aoMesmoTempo(envio, envio).stream().sorted().toList());
        assertEquals(1, noBanco(id).getHistorico().stream().filter(e -> e.getEvento() == EventoOrcamentoEnum.ENVIADO).count());
    }

    @Test
    void trocaDePaciente_RevisaoNaRecusaEExclusao_ELimitesDeTexto() throws Exception {
        JsonNode o = rascunho();
        String url = BASE + "/" + id(o);
        Paciente outro = paciente(clinica, Paciente.TipoPaciente.PARTICULAR);
        campoRecusado(chamar(HttpMethod.PUT, url, dono, "{\"pacienteId\":\"" + outro.getId() + "\",\"revisao\":"
                + o.get("revisao").asLong() + "}"), "pacienteId");
        campoRecusado(chamar(HttpMethod.DELETE, url, dono, null), "revisao");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(item(1), "\"observacoes\":\"" + "a".repeat(1001) + "\"")),
                "observacoes");
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(item(1, "\"descricao\":\"" + "a".repeat(501) + "\""), "")),
                "itens[0].descricao");
        campoRecusado(chamar(HttpMethod.PUT, BASE + "/configuracao", dono,
                "{\"observacaoPadrao\":\"" + "a".repeat(1001) + "\"}"), "observacaoPadrao");

        JsonNode enviado = acao(id(o), "enviar");
        campoRecusado(chamar(HttpMethod.POST, url + "/recusar", dono,
                "{\"dataResposta\":\"" + hoje + "\",\"anotacao\":\"" + "a".repeat(501) + "\"}"), "anotacao");
        erro(chamar(HttpMethod.POST, url + "/recusar", dono, "{\"dataResposta\":\"" + hoje + "\",\"revisao\":"
                + (enviado.get("revisao").asLong() - 1) + "}"), 409,
                "Este orçamento foi alterado por outra pessoa. Atualize a página e tente novamente.");
    }

    @Test
    void faceNulaERecusada() throws Exception {
        campoRecusado(chamar(HttpMethod.POST, BASE, dono, corpo(item(100, "\"faces\":[null]"), "")), "itens[0].faces[0]");
    }

    /** Uma consulta por coleção, qualquer que seja o número de itens. */
    @Test
    void gravacaoComCinquentaItens_ConsultaCadaColecaoUmaVez() throws Exception {
        String itens = java.util.stream.IntStream.range(0, 50).mapToObj(i -> item(100,
                "\"dentistaId\":\"" + dentista.getId() + "\",\"procedimentoOrigemId\":\""
                        + orcado(paciente, StatusProcedimentoEnum.ORCADO).getId() + "\""))
                .collect(java.util.stream.Collectors.joining(","));
        clearInvocations(espiao);

        criar(corpo(itens, ""));

        verify(espiao, times(1)).find(any(Query.class), eq(Dentista.class));
        verify(espiao, times(1)).find(any(Query.class), eq(Procedimento.class));
        verify(espiao, times(1)).findDistinct(any(Query.class), anyString(), eq(ContaReceber.class), eq(String.class));
    }
}
