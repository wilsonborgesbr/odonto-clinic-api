package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaApiException;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovaCobranca;
import com.example.demo.asaasfinanceiro.AsaasFinanceiroIndices;
import com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Paciente;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaPacienteRepository;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.service.ContaReceberService;
import com.example.demo.service.RecebimentosContaReceber;
import com.example.demo.util.FusoBrasil;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Baixa manual com a forma de pagamento usada, histórico de recebimentos (manual, edição e Asaas) e o conflito entre a
 * baixa manual e uma cobrança Asaas aberta na mesma conta.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_recebimentos",
        "asaas-financeiro.encryption-key=" + AsaasFinanceiroIntegracaoTest.CHAVE_AES,
        "asaas-financeiro.webhook-base-url=https://api.bokka.test",
        "asaas-financeiro.ambiente=PRODUCAO",
        "asaas-financeiro.consulta-timeout-ms=2000"})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class RecebimentoContaReceberIntegracaoTest extends AssinaturaTestBase {

    private static final String CHAVE_ASAAS = AsaasFinanceiroIntegracaoTest.CHAVE_ASAAS;
    private static final String TOKEN_CLINICA = "e".repeat(64);
    private static final String COBRANCAS = "/api/financeiro/asaas/cobrancas";
    private static final String CONTAS = "/api/contas-receber/";

    @MockitoBean AsaasClinicaClient asaasClinica;
    @Autowired AsaasFinanceiroConexaoRepository conexaoRepository;
    @Autowired AsaasCobrancaPacienteRepository cobrancaPacienteRepository;
    @MockitoSpyBean ContaReceberRepository contaRepository;
    @Autowired PacienteRepository pacienteRepository;
    @Autowired CriptografiaAsaasFinanceiro cripto;
    @Autowired AsaasFinanceiroIndices indices;
    @Autowired ContaReceberService contaReceberService;
    @Autowired RecebimentosContaReceber recebimentos;

    private Clinica clinica;
    private User dono;
    private Paciente paciente;
    private LocalDate hoje;

    @BeforeEach
    void preparar() {
        indices.criar();
        reset(asaasClinica);
        hoje = FusoBrasil.hoje();
        when(asaasClinica.buscarClientePorCpfCnpj(any(), anyString())).thenReturn(null);
        when(asaasClinica.criarCliente(any(), any())).thenAnswer(i -> "cus_" + UUID.randomUUID());
        when(asaasClinica.criarCobranca(any(), any())).thenAnswer(i -> {
            NovaCobranca n = i.getArgument(1);
            String id = "pay_" + UUID.randomUUID().toString().substring(0, 12);
            return new AsaasClinicaClient.Cobranca(id, "PENDING", n.billingType(), n.valor(), null, n.vencimento(),
                    "https://www.asaas.com/i/" + id, null, n.externalReference(), false, null, null, null);
        });
        when(asaasClinica.pixQrCode(any(), anyString())).thenReturn(new AsaasClinicaClient.PixQrCode("iVBORw0KGgo=", "000201", null));
        when(asaasClinica.linhaDigitavel(any(), anyString())).thenReturn(new AsaasClinicaClient.LinhaDigitavel("2379", "2379"));
        when(asaasClinica.buscarCobrancasPorReferencia(any(), anyString())).thenReturn(List.of());

        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), HOJE.plusDays(20));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        conectar(clinica);
        paciente = pacienteRepository.save(Paciente.builder().clinicaId(clinica.getId()).nomeCompleto("Maria Souza")
                .cpf("529.982.247-25").ativo(true).createdAt(LocalDateTime.now().minusDays(30))
                .updatedAt(LocalDateTime.now().minusDays(30)).build());
    }

    @AfterEach
    void relogioDeVolta() {
        usarRelogio(Clock.systemUTC());
    }

    // ───────────── apoio ─────────────

    private void conectar(Clinica c) {
        conexaoRepository.save(AsaasFinanceiroConexao.builder().clinicaId(c.getId()).ambiente(AmbienteAsaasEnum.PRODUCAO)
                .apiKeyEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_API_KEY, CHAVE_ASAAS))
                .apiKeyUltimos4(CHAVE_ASAAS.substring(CHAVE_ASAAS.length() - 4)).webhookIdAsaas("wh_" + c.getId())
                .webhookTokenEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN, TOKEN_CLINICA))
                .syncStatus(SyncStatusAsaasEnum.ATIVO).conectadoEm(LocalDateTime.now().withNano(0)).build());
    }

    private void usarRelogio(Clock relogio) {
        Object alvo = AopTestUtils.getTargetObject(contaReceberService);
        ReflectionTestUtils.setField(alvo, "relogio", relogio);
    }

    private ContaReceber conta(double total, double pago) {
        return contaRepository.save(ContaReceber.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .descricao("Restauração").valorTotal(total).valorPago(pago).formaPagamento(FormaPagamentoEnum.PIX)
                .dataVencimento(hoje.plusDays(10)).status(StatusFinanceiroEnum.PENDENTE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private ContaReceber recarregar(ContaReceber conta) {
        return contaRepository.findById(conta.getId()).orElseThrow();
    }

    private Document documentoDaConta(ContaReceber conta) {
        return mongoTemplate.findById(new org.bson.types.ObjectId(conta.getId()), Document.class, "contas_receber");
    }

    private MockHttpServletResponse receber(ContaReceber conta, double valor, FormaPagamentoEnum forma, LocalDate data) throws Exception {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("valor", valor);
        if (forma != null) corpo.put("formaPagamento", forma.name());
        if (data != null) corpo.put("data", data.toString());
        return chamar(HttpMethod.PATCH, CONTAS + conta.getId() + "/pagamento", dono, JSON.writeValueAsString(corpo));
    }

    /** Como a tela de hoje chama: sem corpo e sem Content-Type. */
    private MockHttpServletResponse receberPeloContratoAntigo(ContaReceber conta, String valor) throws Exception {
        Clinica c = clinicaRepository.findById(dono.getClinicaId()).orElseThrow();
        MockHttpServletResponse r = mvc.perform(request(HttpMethod.PATCH, CONTAS + conta.getId() + "/pagamento?valor=" + valor)
                .header("Authorization", "Bearer " + tokenService.generateToken(dono, c.getCodigo(), c.getNome())))
                .andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private MockHttpServletResponse editar(ContaReceber conta, Map<String, Object> mudancas) throws Exception {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("pacienteId", conta.getPacienteId());
        corpo.put("descricao", conta.getDescricao());
        corpo.put("valorTotal", conta.getValorTotal());
        corpo.put("formaPagamento", conta.getFormaPagamento().name());
        corpo.put("dataVencimento", conta.getDataVencimento().toString());
        corpo.put("status", conta.getStatus().name());
        corpo.putAll(mudancas);
        return chamar(HttpMethod.PUT, CONTAS + conta.getId(), dono, JSON.writeValueAsString(corpo));
    }

    private AsaasCobrancaPaciente gerarPix(ContaReceber conta) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, COBRANCAS, dono,
                JSON.writeValueAsString(Map.of("contaReceberId", conta.getId(), "tipo", "PIX")));
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return cobrancaAberta(conta);
    }

    private AsaasCobrancaPaciente cobrancaAberta(ContaReceber conta) {
        return cobrancaPacienteRepository.findByClinicaIdAndContaReceberIdAndAbertaTrue(clinica.getId(), conta.getId()).orElseThrow();
    }

    private AsaasCobrancaPaciente cobranca(String id) {
        return cobrancaPacienteRepository.findById(id).orElseThrow();
    }

    private MockHttpServletResponse webhook(String eventId, String tipo, String pagamento) throws Exception {
        MockHttpServletResponse r = mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/" + clinica.getId())
                .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", TOKEN_CLINICA)
                .content(AssinaturaTestBase.evento(eventId, tipo, pagamento))
                .with(req -> {
                    req.setRemoteAddr("10.88." + (clinica.getId().hashCode() & 0xff) + ".1");
                    return req;
                })).andReturn().getResponse();
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return r;
    }

    private static String pagamento(String id, String status, String billingType, String valor, String referencia) {
        return "{\"object\":\"payment\",\"id\":\"" + id + "\",\"customer\":\"cus_x\",\"billingType\":\"" + billingType
                + "\",\"status\":\"" + status + "\",\"value\":" + valor + ",\"dueDate\":\"2026-12-20\",\"externalReference\":\""
                + referencia + "\",\"clientPaymentDate\":\"2026-12-05\",\"paymentDate\":\"2026-12-05\"}";
    }

    private static Map<String, String> mensagens(MockHttpServletResponse r) throws Exception {
        JsonNode m = JSON.readTree(r.getContentAsString()).get("mensagem");
        Map<String, String> mapa = new LinkedHashMap<>();
        m.properties().forEach(e -> mapa.put(e.getKey(), e.getValue().asString()));
        return mapa;
    }

    // ───────────── baixa manual com a forma usada ─────────────

    @Test
    void baixaParcial_GuardaForma_Data_Quem_EAComparacaoComAPrevista() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);

        MockHttpServletResponse r = receber(conta, 30.0, FormaPagamentoEnum.CARTAO_DEBITO, null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode rec = json(r).get("recebimentos").get(0);
        assertEquals(30.0, rec.get("valor").asDouble(), 0.001);
        assertEquals("CARTAO_DEBITO", rec.get("forma").asString());
        assertEquals("PIX", rec.get("formaPrevista").asString());
        assertFalse(rec.get("formaConfere").asBoolean(), "mudou: previsto Pix, pago no débito");
        assertEquals("MANUAL", rec.get("origem").asString());
        assertEquals(hoje.toString(), rec.get("data").asString());
        assertEquals(dono.getId(), rec.get("registradoPorUserId").asString());
        assertEquals(dono.getName(), rec.get("registradoPorNome").asString());
        assertNotNull(rec.get("id").asString());

        ContaReceber depois = recarregar(conta);
        assertEquals(30.0, depois.getValorPago(), 0.001);
        assertEquals(StatusFinanceiroEnum.PENDENTE, depois.getStatus());
        assertNull(depois.getDataPagamento());
    }

    @Test
    void baixaDoSaldo_QuitaComADataInformada_EFormaQueBate() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        receber(conta, 40.0, FormaPagamentoEnum.DINHEIRO, null);
        LocalDate ontem = hoje.minusDays(1);

        MockHttpServletResponse r = receber(conta, 60.0, FormaPagamentoEnum.PIX, ontem);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertTrue(json(r).get("recebimentos").get(1).get("formaConfere").asBoolean());
        ContaReceber depois = recarregar(conta);
        assertEquals(100.0, depois.getValorPago(), 0.001);
        assertEquals(StatusFinanceiroEnum.PAGO, depois.getStatus());
        assertEquals(ontem, depois.getDataPagamento());
        assertEquals(List.of(40.0, 60.0), depois.getRecebimentos().stream().map(Recebimento::getValor).toList());
    }

    @Test
    void valorAcimaDoSaldo_DataFutura_ContaPagaOuCancelada_SaoRecusados_SemGravarNada() throws Exception {
        ContaReceber conta = conta(100.0, 40.0);

        MockHttpServletResponse acima = receber(conta, 60.01, FormaPagamentoEnum.PIX, null);
        assertEquals(400, acima.getStatus());
        assertEquals(Map.of("valor", "O valor recebido não pode passar o saldo em aberto (R$ 60,00)."), mensagens(acima));

        MockHttpServletResponse futura = receber(conta, 10.0, FormaPagamentoEnum.PIX, hoje.plusDays(1));
        assertEquals(400, futura.getStatus());
        assertEquals(Map.of("data", "A data do recebimento não pode estar no futuro."), mensagens(futura));

        assertEquals(40.0, recarregar(conta).getValorPago(), 0.001);
        assertNull(recarregar(conta).getRecebimentos());

        ContaReceber paga = conta(100.0, 100.0);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(paga.getId())),
                new Update().set("status", StatusFinanceiroEnum.PAGO), ContaReceber.class);
        erro(receber(paga, 1.0, FormaPagamentoEnum.PIX, null), 400, "Esta conta a receber já está paga.");

        ContaReceber cancelada = conta(100.0, 0.0);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(cancelada.getId())),
                new Update().set("status", StatusFinanceiroEnum.CANCELADO), ContaReceber.class);
        erro(receber(cancelada, 1.0, FormaPagamentoEnum.PIX, null), 400, "Esta conta a receber está cancelada.");
    }

    @Test
    void corpoSemForma_OuValorInvalido_DaErroDeCampo() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);

        MockHttpServletResponse semForma = receber(conta, 10.0, null, null);
        assertEquals(400, semForma.getStatus());
        assertEquals(Map.of("formaPagamento", "Informe a forma de pagamento usada."), mensagens(semForma));

        MockHttpServletResponse zero = receber(conta, 0.0, FormaPagamentoEnum.PIX, null);
        assertEquals(400, zero.getStatus());
        assertEquals(Map.of("valor", "Valor recebido deve ser maior que zero."), mensagens(zero));

        assertEquals(0.0, recarregar(conta).getValorPago(), 0.001);
    }

    @Test
    void valorQueArredondaParaZero_ERecusado_SemHistoricoNemCancelarACobranca() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta).getAsaasPaymentId();

        MockHttpServletResponse r = receber(conta, 0.001, FormaPagamentoEnum.PIX, null);
        assertEquals(400, r.getStatus());
        assertEquals(Map.of("valor", "Valor recebido deve ser maior que zero."), mensagens(r));

        MockHttpServletResponse antigo = receberPeloContratoAntigo(conta, "0.004");
        assertEquals(400, antigo.getStatus());

        ContaReceber depois = recarregar(conta);
        assertEquals(0.0, depois.getValorPago(), 0.001);
        assertNull(depois.getRecebimentos());
        verify(asaasClinica, never()).removerCobranca(any(), eq(pay));
        assertTrue(cobrancaAberta(conta).getAberta());
    }

    @Test
    void contratoAntigoSemCorpo_ContinuaFuncionando_SemForma() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);

        MockHttpServletResponse r = receberPeloContratoAntigo(conta, "100");

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode rec = json(r).get("recebimentos").get(0);
        assertTrue(rec.get("forma").isNull());
        assertTrue(rec.get("formaConfere").isNull(), "sem forma informada não há comparação");
        assertEquals(StatusFinanceiroEnum.PAGO, recarregar(conta).getStatus());
        erro(receberPeloContratoAntigo(conta(100.0, 0.0), "0"), 400, "Valor recebido deve ser maior que zero.");
        erro(chamar(HttpMethod.PATCH, CONTAS + conta(100.0, 0.0).getId() + "/pagamento", dono, null), 400,
                "Valor recebido deve ser maior que zero.");
    }

    @Test
    void corpoEQueryJuntos_ValeOCorpo() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        MockHttpServletResponse r = chamar(HttpMethod.PATCH, CONTAS + conta.getId() + "/pagamento?valor=100", dono,
                JSON.writeValueAsString(Map.of("valor", 25.0, "formaPagamento", "DINHEIRO")));
        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals(25.0, recarregar(conta).getValorPago(), 0.001);
    }

    @Test
    void dataDoRecebimentoEODiaDeSaoPaulo_MesmoComOServidorJaNoDiaSeguinte() throws Exception {
        usarRelogio(Clock.fixed(Instant.parse("2027-01-01T01:30:00Z"), ZoneOffset.UTC));
        ContaReceber conta = conta(100.0, 0.0);

        receber(conta, 100.0, FormaPagamentoEnum.PIX, null);

        ContaReceber depois = recarregar(conta);
        assertEquals(LocalDate.of(2026, 12, 31), depois.getDataPagamento(), "22h30 de 31/12 em Brasília");
        assertEquals(LocalDate.of(2026, 12, 31), depois.getRecebimentos().get(0).getData());
        MockHttpServletResponse futura = receber(conta(10.0, 0.0), 1.0, FormaPagamentoEnum.PIX, LocalDate.of(2027, 1, 1));
        assertEquals(400, futura.getStatus(), "1/1 ainda é amanhã em Brasília");
    }

    @Test
    void historicoSoLeitura_NaoEntraPelaCriacaoNemPelaEdicao() throws Exception {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("pacienteId", paciente.getId());
        corpo.put("descricao", "Consulta");
        corpo.put("valorTotal", 100.0);
        corpo.put("formaPagamento", "PIX");
        corpo.put("dataVencimento", hoje.plusDays(5).toString());
        corpo.put("status", "PENDENTE");
        corpo.put("recebimentos", List.of(Map.of("valor", 999.0, "forma", "DINHEIRO")));
        MockHttpServletResponse criada = chamar(HttpMethod.POST, "/api/contas-receber", dono, JSON.writeValueAsString(corpo));
        assertEquals(201, criada.getStatus(), criada.getContentAsString());
        ContaReceber conta = contaRepository.findById(json(criada).get("id").asString()).orElseThrow();
        assertNull(conta.getRecebimentos());

        receber(conta, 10.0, FormaPagamentoEnum.PIX, null);
        MockHttpServletResponse editada = editar(recarregar(conta), Map.of("descricao", "Consulta editada", "recebimentos", List.of()));
        assertEquals(200, editada.getStatus(), editada.getContentAsString());
        ContaReceber depois = recarregar(conta);
        assertEquals("Consulta editada", depois.getDescricao());
        assertEquals(1, depois.getRecebimentos().size(), "a edição não apaga o histórico");
        assertEquals(1, json(get(CONTAS + conta.getId(), dono)).get("recebimentos").size());
    }

    @Test
    void edicaoMarcandoPaga_RecebeOSaldoComAFormaDaConta_NoDiaDeSaoPaulo() throws Exception {
        usarRelogio(Clock.fixed(Instant.parse("2026-12-10T02:30:00Z"), ZoneOffset.UTC));
        ContaReceber conta = conta(100.0, 0.0);
        receber(conta, 30.0, FormaPagamentoEnum.DINHEIRO, LocalDate.of(2026, 12, 9));

        MockHttpServletResponse r = editar(recarregar(conta), Map.of("status", "PAGO", "formaPagamento", "BOLETO"));

        assertEquals(200, r.getStatus(), r.getContentAsString());
        ContaReceber depois = recarregar(conta);
        assertEquals(StatusFinanceiroEnum.PAGO, depois.getStatus());
        assertEquals(100.0, depois.getValorPago(), 0.001);
        assertEquals(LocalDate.of(2026, 12, 9), depois.getDataPagamento());
        Recebimento edicao = depois.getRecebimentos().get(1);
        assertEquals(OrigemRecebimentoEnum.EDICAO, edicao.getOrigem());
        assertEquals(70.0, edicao.getValor(), 0.001);
        assertEquals(FormaPagamentoEnum.BOLETO, edicao.getForma());
        assertEquals(FormaPagamentoEnum.BOLETO, edicao.getFormaPrevista());
        assertEquals(dono.getId(), edicao.getRegistradoPorUserId());

        MockHttpServletResponse reaberta = editar(recarregar(conta), Map.of("status", "PENDENTE"));
        assertEquals(200, reaberta.getStatus());
        assertNull(recarregar(conta).getDataPagamento());
        assertEquals(2, recarregar(conta).getRecebimentos().size());
    }

    @Test
    void edicaoQueApagaUmCampo_TiraOCampoDaConta_ComoAntes() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(conta.getId())),
                new Update().set("observacoes", "parcela combinada por telefone"), ContaReceber.class);

        assertEquals(200, editar(recarregar(conta), Map.of("descricao", "Restauração")).getStatus());

        assertNull(recarregar(conta).getObservacoes(), "observação apagada na tela sai da conta");
        assertFalse(documentoDaConta(conta).containsKey("observacoes"));
    }

    @Test
    void edicaoMarcandoPagaJaCoberta_NaoCriaRecebimento() throws Exception {
        ContaReceber conta = conta(100.0, 100.0);
        assertEquals(200, editar(conta, Map.of("status", "PAGO")).getStatus());
        assertNull(recarregar(conta).getRecebimentos());
        assertEquals(StatusFinanceiroEnum.PAGO, recarregar(conta).getStatus());
    }

    @Test
    void somaComAContaDesatualizada_NaoGrava() {
        ContaReceber conta = conta(100.0, 0.0);
        ContaReceber lida = recarregar(conta);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(conta.getId())), new Update().set("valorPago", 50.0),
                ContaReceber.class);

        assertFalse(recebimentos.somar(lida, new BigDecimal("50.00"),
                Recebimento.builder().id("x").valor(50.0).build(), hoje, null, null));
        assertEquals(50.0, recarregar(conta).getValorPago(), 0.001);
        assertNull(recarregar(conta).getRecebimentos());

        ContaReceber cancelada = conta(100.0, 0.0);
        ContaReceber antesDeCancelar = recarregar(cancelada);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(cancelada.getId())),
                new Update().set("status", StatusFinanceiroEnum.CANCELADO), ContaReceber.class);
        assertFalse(recebimentos.somar(antesDeCancelar, BigDecimal.TEN, Recebimento.builder().id("y").build(), hoje, null, null));

        ContaReceber reajustada = conta(100.0, 0.0);
        ContaReceber antesDoReajuste = recarregar(reajustada);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(reajustada.getId())),
                new Update().set("valorTotal", 50.0), ContaReceber.class);
        assertFalse(recebimentos.somar(antesDoReajuste, BigDecimal.TEN, Recebimento.builder().id("z").build(), hoje, null, null));
        assertEquals(0.0, recarregar(reajustada).getValorPago(), 0.001);
    }

    /** A primeira leitura da conta devolve a versão de antes de outro recebimento de R$ 30 que entra logo em seguida. */
    private void outroRecebimentoLogoDepoisDaLeitura(ContaReceber conta) {
        AtomicInteger leituras = new AtomicInteger();
        doAnswer(inv -> {
            ContaReceber lida = mongoTemplate.findById(conta.getId(), ContaReceber.class);
            if (leituras.incrementAndGet() == 1) {
                assertTrue(recebimentos.somar(lida, new BigDecimal("30.00"), Recebimento.builder().id("concorrente").valor(30.0)
                        .forma(FormaPagamentoEnum.DINHEIRO).origem(OrigemRecebimentoEnum.MANUAL).build(), hoje, null, null));
            }
            return java.util.Optional.ofNullable(lida);
        }).when(contaRepository).findByIdAndClinicaId(eq(conta.getId()), anyString());
    }

    @Test
    void baixaManual_ComOutroRecebimentoNoMeio_ReconfereOSaldo() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        outroRecebimentoLogoDepoisDaLeitura(conta);

        MockHttpServletResponse r = receber(conta, 80.0, FormaPagamentoEnum.PIX, null);

        assertEquals(400, r.getStatus(), "depois dos R$ 30 o saldo é R$ 70");
        assertEquals(Map.of("valor", "O valor recebido não pode passar o saldo em aberto (R$ 70,00)."), mensagens(r));
        ContaReceber depois = mongoTemplate.findById(conta.getId(), ContaReceber.class);
        assertEquals(30.0, depois.getValorPago(), 0.001, "o recebimento do meio não se perde");
        assertEquals(1, depois.getRecebimentos().size());
    }

    @Test
    void edicaoMarcandoPaga_ComOutroRecebimentoNoMeio_RecebeSoOQueFalta() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        outroRecebimentoLogoDepoisDaLeitura(conta);

        assertEquals(200, editar(conta, Map.of("status", "PAGO")).getStatus());

        ContaReceber depois = mongoTemplate.findById(conta.getId(), ContaReceber.class);
        assertEquals(100.0, depois.getValorPago(), 0.001);
        assertEquals(List.of(30.0, 70.0), depois.getRecebimentos().stream().map(Recebimento::getValor).toList(),
                "a soma do histórico bate com o valor pago");
    }

    @Test
    void baixasSimultaneas_NuncaPassamDoTotal_NemSePerdem() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        int pedidos = 8;
        ExecutorService pool = Executors.newFixedThreadPool(pedidos);
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Integer>> respostas = new ArrayList<>();
        for (int i = 0; i < pedidos; i++) {
            Callable<Integer> pedido = () -> {
                largada.await();
                return receber(conta, 20.0, FormaPagamentoEnum.PIX, null).getStatus();
            };
            respostas.add(pool.submit(pedido));
        }
        largada.countDown();
        int aceitas = 0;
        for (Future<Integer> f : respostas) {
            int status = f.get();
            assertTrue(status == 200 || status == 400 || status == 409, "status " + status);
            if (status == 200) aceitas++;
        }
        pool.shutdown();

        ContaReceber depois = recarregar(conta);
        assertTrue(aceitas <= 5);
        assertEquals(20.0 * aceitas, depois.getValorPago(), 0.001);
        assertEquals(aceitas, depois.getRecebimentos().size());
    }

    // ───────────── baixa manual x cobrança Asaas aberta ─────────────

    @Test
    void baixaManualParcial_CancelaACobrancaAberta_EANovaSaiPeloSaldo() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        AsaasCobrancaPaciente pix = gerarPix(conta);

        assertEquals(200, receber(conta, 40.0, FormaPagamentoEnum.DINHEIRO, null).getStatus());

        verify(asaasClinica).removerCobranca(any(), eq(pix.getAsaasPaymentId()));
        AsaasCobrancaPaciente depois = cobranca(pix.getId());
        assertEquals(StatusCobrancaAsaasEnum.REMOVIDA, depois.getStatus());
        assertFalse(depois.getAberta());
        assertTrue(depois.getCanceladaPeloBokka());

        gerarPix(conta);
        ArgumentCaptor<NovaCobranca> nova = ArgumentCaptor.forClass(NovaCobranca.class);
        verify(asaasClinica, times(2)).criarCobranca(any(), nova.capture());
        assertEquals(0, new BigDecimal("60.00").compareTo(nova.getAllValues().get(1).valor()), "a nova cobra só o saldo");
    }

    @Test
    void pixPagoMesmoAssim_SomaSoOSaldo_OExcedenteFicaNaCobranca_EEstornoDesfazSoOQueEntrou() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        AsaasCobrancaPaciente pix = gerarPix(conta);
        String pay = pix.getAsaasPaymentId();
        doThrow(new AsaasClinicaApiException(400, "invalid_action")).when(asaasClinica).removerCobranca(any(), eq(pay));
        receber(conta, 40.0, FormaPagamentoEnum.DINHEIRO, null);

        String pago = pagamento(pay, "RECEIVED", "PIX", "100.00", conta.getId());
        webhook("evt_pago", "PAYMENT_RECEIVED", pago);
        webhook("evt_pago", "PAYMENT_RECEIVED", pago);
        webhook("evt_pago_2", "PAYMENT_RECEIVED", pago);
        // Gravação da cobrança caída depois da baixa: a nova entrega acha a marca e repete o que entrou, sem somar
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(pix.getId())),
                new Update().set("status", StatusCobrancaAsaasEnum.PENDENTE).set("aberta", true)
                        .unset("valorBaixado").unset("valorExcedente"), AsaasCobrancaPaciente.class);
        webhook("evt_pago_3", "PAYMENT_RECEIVED", pago);

        ContaReceber depois = recarregar(conta);
        assertEquals(100.0, depois.getValorPago(), 0.001, "nunca passa do total");
        assertEquals(StatusFinanceiroEnum.PAGO, depois.getStatus());
        assertEquals(2, depois.getRecebimentos().size());
        Recebimento doAsaas = depois.getRecebimentos().get(1);
        assertEquals(OrigemRecebimentoEnum.ASAAS, doAsaas.getOrigem());
        assertEquals(60.0, doAsaas.getValor(), 0.001);
        assertEquals(FormaPagamentoEnum.PIX, doAsaas.getForma());
        assertEquals(FormaPagamentoEnum.PIX, doAsaas.getFormaPrevista());
        assertEquals(pay, doAsaas.getAsaasPaymentId());
        assertEquals(LocalDate.of(2026, 12, 5), doAsaas.getData());
        AsaasCobrancaPaciente c = cobranca(pix.getId());
        assertEquals(0, new BigDecimal("60.00").compareTo(c.getValorBaixado()));
        assertEquals(0, new BigDecimal("40.00").compareTo(c.getValorExcedente()));
        assertTrue(c.getPagamentoEmDuplicidade());
        JsonNode resposta = json(get(COBRANCAS + "/conta/" + conta.getId(), dono));
        assertEquals(40.0, resposta.get("valorExcedente").asDouble(), 0.001);
        assertTrue(resposta.get("pagamentoEmDuplicidade").asBoolean());

        webhook("evt_estorno", "PAYMENT_REFUNDED", pagamento(pay, "REFUNDED", "PIX", "100.00", conta.getId()));
        ContaReceber estornada = recarregar(conta);
        assertEquals(40.0, estornada.getValorPago(), 0.001, "sai só o que o Pix somou");
        assertEquals(StatusFinanceiroEnum.PENDENTE, estornada.getStatus());
        assertNotNull(estornada.getRecebimentos().get(1).getEstornadoEm());
        assertNull(estornada.getRecebimentos().get(0).getEstornadoEm(), "o recebimento manual fica como estava");
    }

    @Test
    void contaQuitadaAMao_PixPagoDepois_NadaSomado_ExcedenteEOValorInteiro() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta).getAsaasPaymentId();
        receber(conta, 100.0, FormaPagamentoEnum.DINHEIRO, null);

        webhook("evt_dup", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "PIX", "100.00", conta.getId()));

        assertEquals(100.0, recarregar(conta).getValorPago(), 0.001);
        assertEquals(1, recarregar(conta).getRecebimentos().size());
        AsaasCobrancaPaciente c = cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow();
        assertTrue(c.getPagamentoEmDuplicidade());
        assertEquals(0, new BigDecimal("100.00").compareTo(c.getValorExcedente()));
    }

    @Test
    void contaCanceladaComSaldo_PixPagoDepois_NadaSomado() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta).getAsaasPaymentId();
        doThrow(new AsaasClinicaApiException(503, "")).when(asaasClinica).removerCobranca(any(), eq(pay));
        assertEquals(200, editar(conta, Map.of("status", "CANCELADO")).getStatus());

        webhook("evt_cancelada", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "PIX", "100.00", conta.getId()));

        ContaReceber depois = recarregar(conta);
        assertEquals(0.0, depois.getValorPago(), 0.001);
        assertEquals(StatusFinanceiroEnum.CANCELADO, depois.getStatus());
        assertNull(depois.getRecebimentos());
        AsaasCobrancaPaciente c = cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow();
        assertTrue(c.getPagamentoEmDuplicidade());
        assertEquals(0, new BigDecimal("100.00").compareTo(c.getValorExcedente()));
    }

    @Test
    void contaPagaPeloAsaas_ABaixaManualDaTelaDesatualizadaERecusada() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta).getAsaasPaymentId();
        webhook("evt_1", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "PIX", "100.00", conta.getId()));

        erro(receber(conta, 100.0, FormaPagamentoEnum.DINHEIRO, null), 400, "Esta conta a receber já está paga.");
        assertEquals(100.0, recarregar(conta).getValorPago(), 0.001);
    }

    @Test
    void remocaoRecusadaOuAsaasFora_ABaixaManualValeMesmoAssim_ECobrancaFicaAberta() throws Exception {
        ContaReceber recusada = conta(100.0, 0.0);
        String payRecusado = gerarPix(recusada).getAsaasPaymentId();
        doThrow(new AsaasClinicaApiException(400, "invalid_action")).when(asaasClinica).removerCobranca(any(), eq(payRecusado));
        assertEquals(200, receber(recusada, 10.0, FormaPagamentoEnum.DINHEIRO, null).getStatus());
        assertEquals(StatusCobrancaAsaasEnum.PENDENTE, cobrancaAberta(recusada).getStatus());

        ContaReceber fora = conta(100.0, 0.0);
        String payFora = gerarPix(fora).getAsaasPaymentId();
        doThrow(new AsaasClinicaApiException(503, "")).when(asaasClinica).removerCobranca(any(), eq(payFora));
        assertEquals(200, receber(fora, 10.0, FormaPagamentoEnum.DINHEIRO, null).getStatus());
        assertTrue(cobrancaAberta(fora).getAberta());
        assertEquals(10.0, recarregar(fora).getValorPago(), 0.001);
    }

    @Test
    void cobrancaJaRemovidaNoAsaas_404_MarcaRemovida() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        AsaasCobrancaPaciente pix = gerarPix(conta);
        doThrow(new AsaasClinicaApiException(404, "not_found")).when(asaasClinica).removerCobranca(any(), eq(pix.getAsaasPaymentId()));

        receber(conta, 10.0, FormaPagamentoEnum.DINHEIRO, null);

        assertEquals(StatusCobrancaAsaasEnum.REMOVIDA, cobranca(pix.getId()).getStatus());
    }

    @Test
    void chaveRecusadaNaRemocao_MarcaAConexao() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        AsaasCobrancaPaciente pix = gerarPix(conta);
        doThrow(new AsaasClinicaApiException(401, "")).when(asaasClinica).removerCobranca(any(), anyString());

        assertEquals(200, receber(conta, 10.0, FormaPagamentoEnum.DINHEIRO, null).getStatus());

        assertEquals(SyncStatusAsaasEnum.ERRO_AUTH, conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getSyncStatus());
        assertTrue(cobranca(pix.getId()).getAberta());
    }

    @Test
    void semConexao_OuCobrancaAindaSendoCriada_NaoChamaOAsaas() throws Exception {
        ContaReceber criando = conta(100.0, 0.0);
        AsaasCobrancaPaciente reserva = cobrancaPacienteRepository.save(AsaasCobrancaPaciente.builder().clinicaId(clinica.getId()).contaReceberId(criando.getId())
                .tipo(TipoCobrancaAsaasEnum.PIX).status(StatusCobrancaAsaasEnum.CRIANDO).aberta(true)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        assertEquals(200, receber(criando, 10.0, FormaPagamentoEnum.DINHEIRO, null).getStatus());

        ContaReceber semConexao = conta(100.0, 0.0);
        AsaasCobrancaPaciente pix = gerarPix(semConexao);
        conexaoRepository.deleteAll(conexaoRepository.findAll().stream().filter(c -> c.getClinicaId().equals(clinica.getId())).toList());
        assertEquals(200, receber(semConexao, 10.0, FormaPagamentoEnum.DINHEIRO, null).getStatus());

        verify(asaasClinica, never()).removerCobranca(any(), any());
        assertTrue(cobranca(pix.getId()).getAberta());
        assertEquals(StatusCobrancaAsaasEnum.CRIANDO, cobranca(reserva.getId()).getStatus(), "a reserva em criação fica como está");
    }

    @Test
    void edicaoParaPagaOuCancelada_EExclusao_CancelamACobranca_EdicaoComumNao() throws Exception {
        ContaReceber comum = conta(100.0, 0.0);
        String payComum = gerarPix(comum).getAsaasPaymentId();
        assertEquals(200, editar(comum, Map.of("descricao", "só a descrição", "valorTotal", 100.001)).getStatus());
        verify(asaasClinica, never()).removerCobranca(any(), eq(payComum));

        ContaReceber comDesconto = conta(100.0, 0.0);
        String payDesconto = gerarPix(comDesconto).getAsaasPaymentId();
        assertEquals(200, editar(comDesconto, Map.of("valorTotal", 80.0)).getStatus());
        verify(asaasClinica).removerCobranca(any(), eq(payDesconto));
        assertEquals(StatusFinanceiroEnum.PENDENTE, recarregar(comDesconto).getStatus());
        assertEquals(0, new BigDecimal("80.00").compareTo(gerarPix(comDesconto).getValor()), "a nova cobrança sai pelo total novo");

        ContaReceber comAcrescimo = conta(100.0, 0.0);
        String payAcrescimo = gerarPix(comAcrescimo).getAsaasPaymentId();
        assertEquals(200, editar(comAcrescimo, Map.of("valorTotal", 120.0)).getStatus());
        verify(asaasClinica).removerCobranca(any(), eq(payAcrescimo));

        ContaReceber paga = conta(100.0, 0.0);
        String payPaga = gerarPix(paga).getAsaasPaymentId();
        assertEquals(200, editar(paga, Map.of("status", "PAGO")).getStatus());
        verify(asaasClinica).removerCobranca(any(), eq(payPaga));

        ContaReceber cancelada = conta(100.0, 0.0);
        String payCancelada = gerarPix(cancelada).getAsaasPaymentId();
        assertEquals(200, editar(cancelada, Map.of("status", "CANCELADO")).getStatus());
        verify(asaasClinica).removerCobranca(any(), eq(payCancelada));

        ContaReceber apagada = conta(100.0, 0.0);
        AsaasCobrancaPaciente pixApagada = gerarPix(apagada);
        assertEquals(204, chamar(HttpMethod.DELETE, CONTAS + apagada.getId(), dono, null).getStatus());
        verify(asaasClinica).removerCobranca(any(), eq(pixApagada.getAsaasPaymentId()));
        assertEquals(StatusCobrancaAsaasEnum.REMOVIDA, cobranca(pixApagada.getId()).getStatus());
    }

    @Test
    void edicaoDaContaNaoApagaAsMarcasDoAsaas_EReentregaNaoSomaDeNovo() throws Exception {
        ContaReceber conta = conta(300.0, 0.0);
        AsaasCobrancaPaciente pix = gerarPix(conta);
        String pay = pix.getAsaasPaymentId();
        String pago = pagamento(pay, "RECEIVED", "PIX", "100.00", conta.getId());
        // Pagamento parcial do Pix (valor alterado no painel): a conta continua aberta
        webhook("evt_a", "PAYMENT_RECEIVED", pago);
        assertEquals(100.0, recarregar(conta).getValorPago(), 0.001);

        assertEquals(200, editar(recarregar(conta), Map.of("descricao", "editada depois do Pix")).getStatus());
        assertNotNull(documentoDaConta(conta).get("asaasPagamentosBaixados"), "a edição preserva a marca");

        // A cobrança local volta a aberta, como se a gravação dela tivesse caído depois da baixa: só a marca segura
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(pix.getId())),
                new Update().set("status", StatusCobrancaAsaasEnum.PENDENTE).set("aberta", true), AsaasCobrancaPaciente.class);
        webhook("evt_b", "PAYMENT_RECEIVED", pago);
        assertEquals(100.0, recarregar(conta).getValorPago(), 0.001, "a reentrega não soma de novo");
        assertEquals(1, recarregar(conta).getRecebimentos().size());
    }

    @Test
    void formaDoRecebimentoDoAsaas_BoletoEDinheiroNoPainel() throws Exception {
        ContaReceber boleto = conta(100.0, 0.0);
        String payBoleto = gerarPix(boleto).getAsaasPaymentId();
        webhook("evt_boleto", "PAYMENT_RECEIVED", pagamento(payBoleto, "RECEIVED", "BOLETO", "100.00", boleto.getId()));
        Recebimento r = recarregar(boleto).getRecebimentos().get(0);
        assertEquals(FormaPagamentoEnum.BOLETO, r.getForma());
        assertEquals(Boolean.FALSE, r.formaConfere(), "a conta previa Pix");

        ContaReceber dinheiro = conta(100.0, 0.0);
        String payDinheiro = gerarPix(dinheiro).getAsaasPaymentId();
        webhook("evt_caixa", "PAYMENT_RECEIVED", pagamento(payDinheiro, "RECEIVED_IN_CASH", "PIX", "100.00", dinheiro.getId()));
        assertEquals(FormaPagamentoEnum.DINHEIRO, recarregar(dinheiro).getRecebimentos().get(0).getForma());
    }

    @Test
    void fichaDoPaciente_TrazFormaPrevista_Recebimentos_ECobrancaCanceladaPeloBokka() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        gerarPix(conta);
        receber(conta, 40.0, FormaPagamentoEnum.CARTAO_CREDITO, null);

        JsonNode ficha = json(get(COBRANCAS + "/paciente/" + paciente.getId(), dono)).get(0);

        assertEquals("PIX", ficha.get("formaPagamento").asString());
        assertEquals("CARTAO_CREDITO", ficha.get("recebimentos").get(0).get("forma").asString());
        assertFalse(ficha.get("recebimentos").get(0).get("formaConfere").asBoolean());
        assertTrue(ficha.get("cobranca").get("canceladaPeloBokka").asBoolean());
        assertEquals("REMOVIDA", ficha.get("cobranca").get("status").asString());
    }
}
