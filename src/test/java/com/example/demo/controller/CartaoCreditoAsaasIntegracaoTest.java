package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovaCobranca;
import com.example.demo.asaasfinanceiro.AsaasFinanceiroIndices;
import com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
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
import com.example.demo.repository.AsaasFinanceiroWebhookEventoRepository;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Cartão de crédito pela conta Asaas da clínica: a cobrança é só um link (o Bokka nunca vê o cartão), o dinheiro cai dias
 * depois da confirmação, e o paciente pode contestar a compra (chargeback) ou receber parte de volta.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_cartao",
        "asaas-financeiro.encryption-key=" + AsaasFinanceiroIntegracaoTest.CHAVE_AES,
        "asaas-financeiro.webhook-base-url=https://api.bokka.test",
        "asaas-financeiro.ambiente=PRODUCAO",
        "asaas-financeiro.consulta-timeout-ms=2000"})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class CartaoCreditoAsaasIntegracaoTest extends AssinaturaTestBase {

    private static final String CHAVE_ASAAS = AsaasFinanceiroIntegracaoTest.CHAVE_ASAAS;
    private static final String TOKEN_CLINICA = "c".repeat(64);
    private static final String COBRANCAS = "/api/financeiro/asaas/cobrancas";
    private static final String CREDITO = "2027-01-06";

    @MockitoBean AsaasClinicaClient asaasClinica;
    @Autowired AsaasFinanceiroConexaoRepository conexaoRepository;
    @Autowired AsaasCobrancaPacienteRepository cobrancaRepository;
    @Autowired AsaasFinanceiroWebhookEventoRepository eventoRepository;
    @Autowired ContaReceberRepository contaRepository;
    @Autowired PacienteRepository pacienteRepository;
    @Autowired CriptografiaAsaasFinanceiro cripto;
    @Autowired AsaasFinanceiroIndices indices;

    private Clinica clinica;
    private User dono;
    private Paciente paciente;

    @BeforeEach
    void preparar() {
        indices.criar();
        reset(asaasClinica);
        when(asaasClinica.buscarClientePorCpfCnpj(any(), anyString())).thenReturn(null);
        when(asaasClinica.criarCliente(any(), any())).thenAnswer(i -> "cus_" + UUID.randomUUID());
        when(asaasClinica.criarCobranca(any(), any())).thenAnswer(i -> {
            NovaCobranca n = i.getArgument(1);
            String id = "pay_" + UUID.randomUUID().toString().substring(0, 12);
            return cobranca(id, "PENDING", n.billingType(), n.valor(), n.externalReference());
        });
        when(asaasClinica.buscarCobrancasPorReferencia(any(), anyString())).thenReturn(List.of());

        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), HOJE.plusDays(20));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        conexaoRepository.save(AsaasFinanceiroConexao.builder().clinicaId(clinica.getId()).ambiente(AmbienteAsaasEnum.PRODUCAO)
                .apiKeyEncrypted(cripto.cifrar(clinica.getId(), CriptografiaAsaasFinanceiro.CAMPO_API_KEY, CHAVE_ASAAS))
                .apiKeyUltimos4(CHAVE_ASAAS.substring(CHAVE_ASAAS.length() - 4)).webhookIdAsaas("wh_" + clinica.getId())
                .webhookTokenEncrypted(cripto.cifrar(clinica.getId(), CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN, TOKEN_CLINICA))
                .syncStatus(SyncStatusAsaasEnum.ATIVO).conectadoEm(LocalDateTime.now().withNano(0)).build());
        paciente = pacienteRepository.save(Paciente.builder().clinicaId(clinica.getId()).nomeCompleto("Maria Souza")
                .cpf("529.982.247-25").ativo(true).createdAt(LocalDateTime.now().minusDays(30))
                .updatedAt(LocalDateTime.now().minusDays(30)).build());
    }

    // ───────────── apoio ─────────────

    private static AsaasClinicaClient.Cobranca cobranca(String id, String status, String tipo, BigDecimal valor, String referencia) {
        return new AsaasClinicaClient.Cobranca(id, status, tipo, valor, null, LocalDate.of(2026, 12, 20),
                "https://www.asaas.com/i/" + id, null, referencia, false, null, null, null);
    }

    private ContaReceber conta(double total, double pago) {
        return contaRepository.save(ContaReceber.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .descricao("Restauração").valorTotal(total).valorPago(pago).formaPagamento(FormaPagamentoEnum.PIX)
                .dataVencimento(FusoBrasil.hoje().plusDays(10)).status(StatusFinanceiroEnum.PENDENTE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private ContaReceber recarregar(ContaReceber conta) {
        return contaRepository.findById(conta.getId()).orElseThrow();
    }

    private void mudarTotal(ContaReceber conta, double total) {
        ContaReceber atual = recarregar(conta);
        atual.setValorTotal(total);
        contaRepository.save(atual);
    }

    private MockHttpServletResponse gerar(ContaReceber conta, String tipo) throws Exception {
        return chamar(HttpMethod.POST, COBRANCAS, dono, JSON.writeValueAsString(Map.of("contaReceberId", conta.getId(), "tipo", tipo)));
    }

    private String gerarCartao(ContaReceber conta) throws Exception {
        MockHttpServletResponse r = gerar(conta, "CREDIT_CARD");
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return cobrancaRepository.findByClinicaIdAndContaReceberIdAndAbertaTrue(clinica.getId(), conta.getId())
                .orElseThrow().getAsaasPaymentId();
    }

    private AsaasCobrancaPaciente cobranca(String paymentId) {
        return cobrancaRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), paymentId).orElseThrow();
    }

    private JsonNode cobrancaNaTela(ContaReceber conta) throws Exception {
        return json(get(COBRANCAS + "/conta/" + conta.getId(), dono));
    }

    private static String estorno(String status, String valor) {
        return "{\"dateCreated\":\"2026-12-10 10:00:00\",\"status\":\"" + status + "\",\"value\":" + valor + "}";
    }

    private static String payment(String id, String status, String valor, String liquido, String extra) {
        return "{\"object\":\"payment\",\"id\":\"" + id + "\",\"customer\":\"cus_x\",\"billingType\":\"CREDIT_CARD\",\"status\":\""
                + status + "\",\"value\":" + valor + (liquido == null ? "" : ",\"netValue\":" + liquido)
                + ",\"dueDate\":\"2026-12-20\",\"confirmedDate\":\"2026-12-05\"" + extra + "}";
    }

    private static String comCredito(String data) {
        return ",\"estimatedCreditDate\":\"" + data + "\"";
    }

    private static String comEstornos(String... estornos) {
        return ",\"refunds\":[" + String.join(",", estornos) + "]";
    }

    /** Cada chamada é um evento novo do Asaas; devolve o resultado gravado. */
    private String evento(String tipo, String payment) throws Exception {
        String eventId = "evt_" + UUID.randomUUID();
        MockHttpServletResponse r = mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/" + clinica.getId())
                .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", TOKEN_CLINICA)
                .content(AssinaturaTestBase.evento(eventId, tipo, payment))
                .with(req -> {
                    req.setRemoteAddr("10.78." + (clinica.getId().hashCode() & 0xff) + ".1");
                    return req;
                })).andReturn().getResponse();
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return eventoRepository.findByClinicaIdAndEventId(clinica.getId(), eventId).orElseThrow().getResultado();
    }

    private void confirmar(String pay, String valor, String liquido) throws Exception {
        assertEquals("PROCESSADO", evento("PAYMENT_CONFIRMED", payment(pay, "CONFIRMED", valor, liquido, comCredito(CREDITO))));
    }

    private void contestar(String pay, String valor) throws Exception {
        assertEquals("PROCESSADO", evento("PAYMENT_CHARGEBACK_REQUESTED", payment(pay, "CHARGEBACK_REQUESTED", valor, null, "")));
    }

    private void assertConta(ContaReceber conta, double pago, StatusFinanceiroEnum status) {
        ContaReceber atual = recarregar(conta);
        assertEquals(pago, atual.getValorPago(), 0.001);
        assertEquals(status, atual.getStatus());
    }

    private List<Recebimento> ativos(ContaReceber conta) {
        List<Recebimento> todos = recarregar(conta).getRecebimentos();
        return todos == null ? List.of() : todos.stream().filter(r -> r.getEstornadoEm() == null).toList();
    }

    private static void assertDinheiro(String esperado, BigDecimal valor) {
        assertNotNull(valor);
        assertEquals(0, new BigDecimal(esperado).compareTo(valor), "esperado " + esperado + ", veio " + valor);
    }

    private long versao() throws Exception {
        return json(get("/api/financeiro/versao", dono)).get("versao").asLong();
    }

    /** A cobrança como estava antes do último evento: o servidor caiu depois de mexer na conta e antes de gravá-la. */
    private void voltar(AsaasCobrancaPaciente antes) {
        mongoTemplate.remove(Query.query(Criteria.where("id").is(antes.getId())), AsaasCobrancaPaciente.class);
        antes.setVersao(null);
        cobrancaRepository.save(antes);
    }

    private void reservaIncerta(ContaReceber conta) {
        cobrancaRepository.save(AsaasCobrancaPaciente.builder().clinicaId(clinica.getId()).contaReceberId(conta.getId())
                .pacienteId(paciente.getId()).tipo(TipoCobrancaAsaasEnum.CREDIT_CARD).status(StatusCobrancaAsaasEnum.INCERTA)
                .aberta(true).createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    // ───────────── gerar ─────────────

    @Test
    void gerarCartao_SoOLinkDoAsaas_SemBuscarPixNemBoleto() throws Exception {
        ContaReceber conta = conta(300.0, 100.0);

        MockHttpServletResponse r = gerar(conta, "CREDIT_CARD");

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertEquals("CREDIT_CARD", j.get("tipo").asString());
        assertEquals("PENDENTE", j.get("status").asString());
        assertTrue(j.get("linkPagamento").asString().startsWith("https://www.asaas.com/i/pay_"));
        assertTrue(j.get("pix").isNull() && j.get("boleto").isNull());
        assertTrue(j.get("creditoPrevistoEm").isNull() && j.get("valorDevolvido").isNull());
        ArgumentCaptor<NovaCobranca> nova = ArgumentCaptor.forClass(NovaCobranca.class);
        verify(asaasClinica).criarCobranca(any(), nova.capture());
        assertEquals("CREDIT_CARD", nova.getValue().billingType());
        assertDinheiro("200.00", nova.getValue().valor());

        assertEquals(j.get("id").asString(), json(gerar(conta, "CREDIT_CARD")).get("id").asString(), "clique duplo devolve a mesma");
        assertEquals("CREDIT_CARD", cobrancaNaTela(conta).get("tipo").asString());
        verify(asaasClinica, times(1)).criarCobranca(any(), any());
        verify(asaasClinica, never()).pixQrCode(any(), any());
        verify(asaasClinica, never()).linhaDigitavel(any(), any());
        assertConta(conta, 100.0, StatusFinanceiroEnum.PENDENTE);
    }

    @Test
    void cartaoEmAberto_PedirPixDa409ComAFormaCerta_ESemTipoPedeUmaDasTres() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        gerarCartao(conta);
        erro(gerar(conta, "PIX"), 409, "Esta conta já tem uma cobrança no cartão de crédito em aberto no Asaas. "
                + "Use a cobrança atual ou cancele-a no Asaas antes de gerar outra.");

        MockHttpServletResponse semTipo = chamar(HttpMethod.POST, COBRANCAS, dono,
                JSON.writeValueAsString(Map.of("contaReceberId", conta.getId())));
        assertEquals(400, semTipo.getStatus());
        assertTrue(semTipo.getContentAsString().contains("Escolha Pix, boleto ou cartão de crédito."));
    }

    /** Uma clínica que só gera cobranças e nunca abre a tela da conexão também precisa receber os eventos do cartão. */
    @Test
    void gerarCobranca_AtualizaOWebhookDeConexaoAntiga_UmaVez_SemTravarSeOAsaasFalhar() throws Exception {
        org.mockito.Mockito.doThrow(new RuntimeException("caiu")).doNothing()
                .when(asaasClinica).atualizarEventosWebhook(any(), any(), any(), any());
        gerarCartao(conta(100.0, 0.0));
        verify(asaasClinica, org.mockito.Mockito.timeout(3000)).atualizarEventosWebhook(any(), any(), any(), any());
        gerarCartao(conta(100.0, 0.0));
        for (int i = 0; i < 100 && conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getWebhookEventos() == null; i++) {
            Thread.sleep(50);
        }
        assertTrue(conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getWebhookEventos()
                .contains("PAYMENT_CHARGEBACK_REQUESTED"));
        gerarCartao(conta(100.0, 0.0));
        Thread.sleep(300);
        verify(asaasClinica, times(2)).atualizarEventosWebhook(any(), eq("wh_" + clinica.getId()), eq(TOKEN_CLINICA), any());
    }

    // ───────────── confirmado hoje, dinheiro depois ─────────────

    @Test
    void confirmado_QuitaNoDiaComPrevisaoDoCredito_ERecebidoApagaAPrevisao() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);

        confirmar(pay, "100.00", "96.51");

        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
        JsonNode cobranca = cobrancaNaTela(conta);
        assertEquals("CONFIRMADA", cobranca.get("status").asString());
        assertEquals(CREDITO, cobranca.get("creditoPrevistoEm").asString());
        assertEquals("2026-12-05", cobranca.get("pagoEm").asString());
        JsonNode rec = json(get("/api/contas-receber/" + conta.getId(), dono)).get("recebimentos").get(0);
        assertEquals("CARTAO_CREDITO", rec.get("forma").asString());
        assertEquals(CREDITO, rec.get("creditoPrevistoEm").asString());
        assertEquals(96.51, rec.get("valorLiquido").asDouble(), 0.001);
        JsonNode daFicha = json(get(COBRANCAS + "/paciente/" + paciente.getId(), dono)).get(0).get("cobranca");
        assertEquals(CREDITO, daFicha.get("creditoPrevistoEm").asString());

        long antes = versao();
        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", comCredito(CREDITO)));

        assertEquals(StatusCobrancaAsaasEnum.RECEBIDA, cobranca(pay).getStatus());
        assertNull(cobranca(pay).getCreditoPrevistoEm(), "já caiu: nada a receber");
        assertNull(ativos(conta).get(0).getCreditoPrevistoEm());
        assertEquals(antes + 1, versao(), "a tela precisa recarregar");
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
    }

    @Test
    void previsaoQueChegaOuMudaNoutroEvento_EAtualizada_ESemElaNadaSePerde() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        evento("PAYMENT_CONFIRMED", payment(pay, "CONFIRMED", "100.00", "96.51", ""));
        assertNull(cobranca(pay).getCreditoPrevistoEm());

        evento("PAYMENT_CONFIRMED", payment(pay, "CONFIRMED", "100.00", "96.51", comCredito("2027-01-04")));
        assertEquals(LocalDate.of(2027, 1, 4), cobranca(pay).getCreditoPrevistoEm());
        confirmar(pay, "100.00", "96.51");
        assertEquals(LocalDate.parse(CREDITO), ativos(conta).get(0).getCreditoPrevistoEm());

        long antes = versao();
        evento("PAYMENT_CONFIRMED", payment(pay, "CONFIRMED", "100.00", "96.51", ""));
        assertEquals(LocalDate.parse(CREDITO), cobranca(pay).getCreditoPrevistoEm(), "evento sem a data não apaga a que já veio");
        assertEquals(LocalDate.parse(CREDITO), ativos(conta).get(0).getCreditoPrevistoEm());
        assertEquals(antes, versao());
    }

    @Test
    void recebidoDireto_NaoTemPrevisao_ESemFormaNoEventoValeOTipoDaCobranca() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", comCredito(CREDITO))
                .replace("\"billingType\":\"CREDIT_CARD\",", ""));
        assertNull(cobranca(pay).getCreditoPrevistoEm());
        assertNull(ativos(conta).get(0).getCreditoPrevistoEm());
        assertEquals(FormaPagamentoEnum.CARTAO_CREDITO, ativos(conta).get(0).getForma());
    }

    // ───────────── chargeback ─────────────

    @Test
    void contestacaoPerdida_DesfazABaixaUmaVezSo_ETerminaEstornada() throws Exception {
        ContaReceber conta = conta(300.0, 100.0);
        String pay = gerarCartao(conta);
        confirmar(pay, "200.00", "193.02");
        assertConta(conta, 300.0, StatusFinanceiroEnum.PAGO);
        long antes = versao();

        contestar(pay, "200.00");

        assertConta(conta, 100.0, StatusFinanceiroEnum.PENDENTE);
        assertNull(recarregar(conta).getDataPagamento());
        AsaasCobrancaPaciente c = cobranca(pay);
        assertEquals(StatusCobrancaAsaasEnum.CONTESTADA, c.getStatus());
        assertNull(c.getCreditoPrevistoEm());
        assertNull(recarregar(conta).getRecebimentos().get(0).getCreditoPrevistoEm());
        assertTrue(ativos(conta).isEmpty(), "fica no histórico, marcado");
        assertTrue(versao() > antes);
        assertEquals("CONTESTADA", cobrancaNaTela(conta).get("status").asString());

        assertEquals("PROCESSADO", evento("PAYMENT_CHARGEBACK_DISPUTE", payment(pay, "CHARGEBACK_DISPUTE", "200.00", null, "")));
        contestar(pay, "200.00"); // disputa perdida: o Asaas volta a mandar REQUESTED antes do estorno
        assertEquals("PROCESSADO", evento("PAYMENT_REFUNDED", payment(pay, "REFUNDED", "200.00", null, "")));

        assertConta(conta, 100.0, StatusFinanceiroEnum.PENDENTE);
        assertEquals(StatusCobrancaAsaasEnum.ESTORNADA, cobranca(pay).getStatus());
        assertEquals(1, recarregar(conta).getRecebimentos().size());

        assertEquals("IGNORADO_FORA_DE_ORDEM",
                evento("PAYMENT_CHARGEBACK_REQUESTED", payment(pay, "CHARGEBACK_REQUESTED", "200.00", null, "")));
        assertEquals("IGNORADO_FORA_DE_ORDEM", evento("PAYMENT_AWAITING_CHARGEBACK_REVERSAL",
                payment(pay, "AWAITING_CHARGEBACK_REVERSAL", "200.00", null, "")));
        assertEquals(StatusCobrancaAsaasEnum.ESTORNADA, cobranca(pay).getStatus());
        assertConta(conta, 100.0, StatusFinanceiroEnum.PENDENTE);
    }

    @Test
    void contestacaoGanha_RefazABaixaNaDataOriginal_EUmEstornoDepoisAindaDesfaz() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        confirmar(pay, "100.00", "96.51");
        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        contestar(pay, "100.00");
        evento("PAYMENT_CHARGEBACK_DISPUTE", payment(pay, "CHARGEBACK_DISPUTE", "100.00", null, ""));
        assertConta(conta, 0.0, StatusFinanceiroEnum.PENDENTE);

        // Disputa vencida pela clínica: o recebimento volta já, com o repasse a caminho
        assertEquals("PROCESSADO", evento("PAYMENT_AWAITING_CHARGEBACK_REVERSAL",
                payment(pay, "AWAITING_CHARGEBACK_REVERSAL", "100.00", "96.51", comCredito(CREDITO))));

        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
        assertEquals(LocalDate.of(2026, 12, 5), recarregar(conta).getDataPagamento());
        AsaasCobrancaPaciente c = cobranca(pay);
        assertEquals(StatusCobrancaAsaasEnum.CONFIRMADA, c.getStatus());
        assertNull(c.getCreditoPrevistoEm(), "a previsão de antes da disputa não vale mais");
        assertNull(ativos(conta).get(0).getCreditoPrevistoEm());
        assertEquals(2, recarregar(conta).getRecebimentos().size(), "o contestado fica no histórico");
        assertEquals(1, ativos(conta).size());
        assertEquals(96.51, ativos(conta).get(0).getValorLiquido(), 0.001);

        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        assertEquals(StatusCobrancaAsaasEnum.RECEBIDA, cobranca(pay).getStatus());
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);

        evento("PAYMENT_REFUNDED", payment(pay, "REFUNDED", "100.00", null, ""));
        assertConta(conta, 0.0, StatusFinanceiroEnum.PENDENTE);
        assertTrue(ativos(conta).isEmpty());
    }

    @Test
    void contestacaoGanhaAntesDoCredito_VoltaPeloConfirmed_ComATaxaQueChegaDepois() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        evento("PAYMENT_CONFIRMED", payment(pay, "CONFIRMED", "100.00", null, comCredito(CREDITO)));
        contestar(pay, "100.00");

        evento("PAYMENT_CONFIRMED", payment(pay, "CONFIRMED", "100.00", null, comCredito("2027-02-01")));
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
        assertEquals(LocalDate.of(2027, 2, 1), ativos(conta).get(0).getCreditoPrevistoEm());
        assertNull(ativos(conta).get(0).getValorLiquido());

        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        assertEquals(96.51, ativos(conta).get(0).getValorLiquido(), 0.001, "a taxa vai no recebimento que vale, não no contestado");
        assertNull(recarregar(conta).getRecebimentos().get(0).getValorLiquido());
    }

    @Test
    void contestacaoGanhaComCobrancaNovaEmAberto_CancelaANova() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        confirmar(pay, "100.00", "96.51");
        contestar(pay, "100.00");
        when(asaasClinica.pixQrCode(any(), anyString())).thenReturn(new AsaasClinicaClient.PixQrCode("x", "000201", null));
        MockHttpServletResponse nova = gerar(conta, "PIX");
        assertEquals(200, nova.getStatus(), "contestada não ocupa a conta: " + nova.getContentAsString());
        String payNova = cobrancaRepository.findByClinicaIdAndContaReceberIdAndAbertaTrue(clinica.getId(), conta.getId())
                .orElseThrow().getAsaasPaymentId();

        evento("PAYMENT_AWAITING_CHARGEBACK_REVERSAL", payment(pay, "AWAITING_CHARGEBACK_REVERSAL", "100.00", "96.51", ""));

        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
        verify(asaasClinica).removerCobranca(any(), eq(payNova));
        assertEquals(StatusCobrancaAsaasEnum.REMOVIDA, cobranca(payNova).getStatus());
        assertEquals(StatusCobrancaAsaasEnum.CONFIRMADA, cobranca(pay).getStatus());
    }

    @Test
    void contestacaoGanhaDepoisDeRecebidaPorFora_NaoSomaEAvisaODuplicado() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        confirmar(pay, "100.00", "96.51");
        contestar(pay, "100.00");
        assertEquals(200, chamar(HttpMethod.PATCH, "/api/contas-receber/" + conta.getId() + "/pagamento", dono,
                JSON.writeValueAsString(Map.of("valor", 100.0, "formaPagamento", "DINHEIRO"))).getStatus());

        evento("PAYMENT_AWAITING_CHARGEBACK_REVERSAL", payment(pay, "AWAITING_CHARGEBACK_REVERSAL", "100.00", "96.51", ""));

        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
        assertTrue(cobranca(pay).getPagamentoEmDuplicidade());
        assertDinheiro("100.00", cobranca(pay).getValorExcedente());
        assertNull(cobranca(pay).getValorBaixado(), "nada deste pagamento está na conta");

        evento("PAYMENT_REFUNDED", payment(pay, "REFUNDED", "100.00", null, ""));
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
    }

    @Test
    void contestacaoDePagamentoComExcedente_NaoDeixaAvisoVelho() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        mudarTotal(conta, 60.0);
        confirmar(pay, "100.00", "96.51");
        assertDinheiro("40.00", cobranca(pay).getValorExcedente());

        contestar(pay, "100.00");
        assertNull(cobranca(pay).getValorExcedente(), "o dinheiro todo está em disputa: nada a devolver");
        assertNull(cobranca(pay).getPagamentoEmDuplicidade());

        mudarTotal(conta, 100.0);
        evento("PAYMENT_CONFIRMED", payment(pay, "CONFIRMED", "100.00", "96.51", ""));
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
        assertFalse(cobrancaNaTela(conta).get("pagamentoEmDuplicidade").asBoolean());
    }

    @Test
    void quedaNoMeioDaContestacaoEDaVolta_NadaContaDuasVezes() throws Exception {
        ContaReceber conta = conta(300.0, 100.0);
        String pay = gerarCartao(conta);
        confirmar(pay, "200.00", "193.02");
        AsaasCobrancaPaciente paga = cobranca(pay);

        contestar(pay, "200.00");
        AsaasCobrancaPaciente contestada = cobranca(pay);
        voltar(paga);
        contestar(pay, "200.00");
        assertConta(conta, 100.0, StatusFinanceiroEnum.PENDENTE);

        confirmar(pay, "200.00", "193.02");
        voltar(contestada);
        confirmar(pay, "200.00", "193.02");
        assertConta(conta, 300.0, StatusFinanceiroEnum.PAGO);
        assertEquals(1, ativos(conta).size());
        assertDinheiro("200.00", cobranca(pay).getValorBaixado());

        contestar(pay, "200.00");
        assertConta(conta, 100.0, StatusFinanceiroEnum.PENDENTE);
    }

    @Test
    void quedaNaVolta_ValeOQueEntrouAgora_NaoOQueEntrouAntesDaDisputa() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        confirmar(pay, "100.00", "96.51");
        contestar(pay, "100.00");
        mudarTotal(conta, 60.0);
        AsaasCobrancaPaciente contestada = cobranca(pay);

        confirmar(pay, "100.00", "96.51");
        voltar(contestada);
        confirmar(pay, "100.00", "96.51");

        assertConta(conta, 60.0, StatusFinanceiroEnum.PAGO);
        assertDinheiro("60.00", cobranca(pay).getValorBaixado());
        assertDinheiro("40.00", cobranca(pay).getValorExcedente());
    }

    @Test
    void quedaNaBaixaConfirmada_ERecebidaDepois_LimpaAPrevisaoDoRecebimento() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        AsaasCobrancaPaciente aberta = cobranca(pay);
        confirmar(pay, "100.00", "96.51");
        voltar(aberta);

        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        assertNull(ativos(conta).get(0).getCreditoPrevistoEm());
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
    }

    @Test
    void quedaNaBaixaConfirmada_EConfirmedSemData_NaoApagaAPrevisao_MasORecebidoApaga() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        AsaasCobrancaPaciente aberta = cobranca(pay);
        confirmar(pay, "100.00", "96.51");
        voltar(aberta);

        evento("PAYMENT_CONFIRMED", payment(pay, "CONFIRMED", "100.00", "96.51", ""));
        assertEquals(LocalDate.parse(CREDITO), ativos(conta).get(0).getCreditoPrevistoEm());

        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        assertNull(ativos(conta).get(0).getCreditoPrevistoEm(), "já caiu, mesmo com a previsão só no recebimento");
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
    }

    @Test
    void orfaContestadaNaoEAdotada_ADisputaGanhaE() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        reservaIncerta(conta);
        when(asaasClinica.buscarCobrancasPorReferencia(any(), eq(conta.getId()))).thenReturn(List.of(
                cobranca("pay_contestada", "CHARGEBACK_REQUESTED", "CREDIT_CARD", new BigDecimal("100.00"), conta.getId()),
                cobranca("pay_disputa", "CHARGEBACK_DISPUTE", "CREDIT_CARD", new BigDecimal("100.00"), conta.getId()),
                cobranca("pay_estornando", "REFUND_IN_PROGRESS", "CREDIT_CARD", new BigDecimal("100.00"), conta.getId())));
        assertEquals("PENDENTE", json(gerar(conta, "CREDIT_CARD")).get("status").asString());
        verify(asaasClinica, times(1)).criarCobranca(any(), any());

        ContaReceber outra = conta(100.0, 0.0);
        reservaIncerta(outra);
        when(asaasClinica.buscarCobrancasPorReferencia(any(), eq(outra.getId()))).thenReturn(List.of(
                cobranca("pay_ganha", "AWAITING_CHARGEBACK_REVERSAL", "CREDIT_CARD", new BigDecimal("100.00"), outra.getId())));
        assertEquals("CONFIRMADA", json(gerar(outra, "CREDIT_CARD")).get("status").asString());
        verify(asaasClinica, times(1)).criarCobranca(any(), any());
        assertConta(outra, 100.0, StatusFinanceiroEnum.PAGO);
    }

    // ───────────── estorno em processamento e parcial ─────────────

    @Test
    void estornoEmProcessamento_NaoDesfazNadaAteConcluir() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        confirmar(pay, "100.00", "96.51");

        assertEquals("PROCESSADO", evento("PAYMENT_REFUND_IN_PROGRESS", payment(pay, "REFUND_IN_PROGRESS", "100.00", null, "")));
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);
        assertEquals(StatusCobrancaAsaasEnum.CONFIRMADA, cobranca(pay).getStatus());

        evento("PAYMENT_REFUNDED", payment(pay, "REFUNDED", "100.00", null, ""));
        assertConta(conta, 0.0, StatusFinanceiroEnum.PENDENTE);
        assertNull(cobranca(pay).getCreditoPrevistoEm());
    }

    @Test
    void estornoTotalDePagamentoComExcedente_NaoDeixaAvisoDeDevolucao() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        mudarTotal(conta, 60.0);
        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        assertTrue(cobrancaNaTela(conta).get("pagamentoEmDuplicidade").asBoolean());

        evento("PAYMENT_REFUNDED", payment(pay, "REFUNDED", "100.00", null, ""));

        JsonNode tela = cobrancaNaTela(conta);
        assertEquals("ESTORNADA", tela.get("status").asString());
        assertFalse(tela.get("pagamentoEmDuplicidade").asBoolean(), "tudo já voltou ao paciente");
        assertTrue(tela.get("valorExcedente").isNull());
        assertNull(cobranca(pay).getValorBaixado());
        assertConta(conta, 0.0, StatusFinanceiroEnum.PENDENTE);
    }

    @Test
    void estornoParcial_TiraSoODevolvidoDaConta_ReentregaNaoRepete_EOSegundoSoma() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        long antes = versao();

        String parcial = payment(pay, "RECEIVED", "100.00", "96.51", comEstornos(estorno("DONE", "30.00"), estorno("PENDING", "5.00")));
        assertEquals("PROCESSADO", evento("PAYMENT_PARTIALLY_REFUNDED", parcial));
        assertEquals(antes + 1, versao());
        evento("PAYMENT_PARTIALLY_REFUNDED", parcial);
        assertEquals(antes + 1, versao());

        assertConta(conta, 70.0, StatusFinanceiroEnum.PENDENTE);
        assertNull(recarregar(conta).getDataPagamento());
        Recebimento r = ativos(conta).get(0);
        assertEquals(70.0, r.getValor(), 0.001);
        assertEquals(30.0, r.getValorDevolvido(), 0.001);
        assertEquals(66.51, r.getValorLiquido(), 0.001, "a taxa não volta no estorno");
        assertEquals(StatusCobrancaAsaasEnum.RECEBIDA, cobranca(pay).getStatus());
        assertEquals(30.0, cobrancaNaTela(conta).get("valorDevolvido").asDouble(), 0.001);

        evento("PAYMENT_PARTIALLY_REFUNDED", payment(pay, "RECEIVED", "100.00", "96.51",
                comEstornos(estorno("DONE", "30.00"), estorno("DONE", "20.00"), estorno("CANCELLED", "9.00"))));
        assertConta(conta, 50.0, StatusFinanceiroEnum.PENDENTE);
        assertEquals(50.0, ativos(conta).get(0).getValorDevolvido(), 0.001);

        evento("PAYMENT_REFUNDED", payment(pay, "REFUNDED", "100.00", null, ""));
        assertConta(conta, 0.0, StatusFinanceiroEnum.PENDENTE);
    }

    @Test
    void estornoParcialSemNenhumConcluido_NaoMexe_EOConcluidoNoEventoSeguinteVale() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        confirmar(pay, "100.00", "96.51");
        evento("PAYMENT_PARTIALLY_REFUNDED", payment(pay, "CONFIRMED", "100.00", "96.51", comEstornos(estorno("PENDING", "30.00"))));
        assertConta(conta, 100.0, StatusFinanceiroEnum.PAGO);

        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", comEstornos(estorno("DONE", "30.00"))));
        assertConta(conta, 70.0, StatusFinanceiroEnum.PENDENTE);
        assertDinheiro("30.00", cobranca(pay).getValorDevolvido());
    }

    @Test
    void estornoParcial_SaiPrimeiroDoExcedente() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        mudarTotal(conta, 60.0);
        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        assertDinheiro("40.00", cobranca(pay).getValorExcedente());

        evento("PAYMENT_PARTIALLY_REFUNDED", payment(pay, "RECEIVED", "100.00", "96.51", comEstornos(estorno("DONE", "25.00"))));
        assertDinheiro("15.00", cobranca(pay).getValorExcedente());
        assertTrue(cobranca(pay).getPagamentoEmDuplicidade());
        assertConta(conta, 60.0, StatusFinanceiroEnum.PAGO);

        evento("PAYMENT_PARTIALLY_REFUNDED", payment(pay, "RECEIVED", "100.00", "96.51",
                comEstornos(estorno("DONE", "25.00"), estorno("DONE", "25.00"))));
        assertNull(cobranca(pay).getValorExcedente());
        assertFalse(cobranca(pay).getPagamentoEmDuplicidade(), "o excedente já foi todo devolvido");
        assertConta(conta, 50.0, StatusFinanceiroEnum.PENDENTE);
        assertEquals(10.0, ativos(conta).get(0).getValorDevolvido(), 0.001);
        assertDinheiro("50.00", cobranca(pay).getValorBaixado());
    }

    @Test
    void estornoParcial_ContaCanceladaContinuaCancelada_EQuedaNoMeioNaoRepete() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", null, ""));
        ContaReceber cancelada = recarregar(conta);
        cancelada.setStatus(StatusFinanceiroEnum.CANCELADO);
        contaRepository.save(cancelada);
        AsaasCobrancaPaciente antes = cobranca(pay);
        String parcial = payment(pay, "RECEIVED", "100.00", null, comEstornos(estorno("DONE", "30.00")));

        evento("PAYMENT_PARTIALLY_REFUNDED", parcial);
        voltar(antes);
        evento("PAYMENT_PARTIALLY_REFUNDED", parcial);

        assertConta(conta, 70.0, StatusFinanceiroEnum.CANCELADO);
        assertNull(ativos(conta).get(0).getValorLiquido(), "taxa ainda desconhecida");
        assertEquals(30.0, ativos(conta).get(0).getValorDevolvido(), 0.001);
        assertDinheiro("70.00", cobranca(pay).getValorBaixado());
    }

    @Test
    void contestacaoGanhaDepoisDeEstornoParcial_VoltaSoOQueFicou() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarCartao(conta);
        String estornos = comEstornos(estorno("DONE", "30.00"));
        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", ""));
        evento("PAYMENT_PARTIALLY_REFUNDED", payment(pay, "RECEIVED", "100.00", "96.51", estornos));
        contestar(pay, "100.00");
        assertConta(conta, 0.0, StatusFinanceiroEnum.PENDENTE);
        assertEquals("IGNORADO_FORA_DE_ORDEM",
                evento("PAYMENT_PARTIALLY_REFUNDED", payment(pay, "CHARGEBACK_REQUESTED", "100.00", null, estornos)));

        evento("PAYMENT_RECEIVED", payment(pay, "RECEIVED", "100.00", "96.51", estornos));
        assertConta(conta, 70.0, StatusFinanceiroEnum.PENDENTE);
        assertEquals(66.51, ativos(conta).get(0).getValorLiquido(), 0.001);
    }
}
