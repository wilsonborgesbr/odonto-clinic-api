package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaApiException;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NotaFiscal;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovaNotaFiscal;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovoCliente;
import com.example.demo.asaasfinanceiro.AsaasFinanceiroIndices;
import com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemNotaFiscalAsaasEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusNotaFiscalAsaasEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasConfiguracaoFiscal;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.AsaasNotaFiscal;
import com.example.demo.model.AsaasPacienteVinculo;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Endereco;
import com.example.demo.model.Paciente;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaPacienteRepository;
import com.example.demo.repository.AsaasConfiguracaoFiscalRepository;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import com.example.demo.repository.AsaasFinanceiroWebhookEventoRepository;
import com.example.demo.repository.AsaasNotaFiscalRepository;
import com.example.demo.repository.AsaasPacienteVinculoRepository;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * NFS-e pelo Asaas da clínica (Fase 2): emissão idempotente vinculada ou avulsa, valor limitado ao recebido, travas do
 * tomador, cancelamento, webhook INVOICE_* (reentrega e fora de ordem), alerta de estorno e chargeback, isolamento entre
 * clínicas, permissão e plano, sem dado pessoal no log.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_notas",
        "asaas-financeiro.encryption-key=" + AsaasFinanceiroIntegracaoTest.CHAVE_AES,
        "asaas-financeiro.webhook-base-url=https://api.bokka.test",
        "asaas-financeiro.ambiente=PRODUCAO",
        "asaas-financeiro.consulta-timeout-ms=2000"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class AsaasNotaFiscalIntegracaoTest extends AssinaturaTestBase {

    private static final String CHAVE_ASAAS = AsaasFinanceiroIntegracaoTest.CHAVE_ASAAS;
    private static final String TOKEN_CLINICA = "f".repeat(64);
    private static final String NOTAS = "/api/financeiro/asaas/notas";
    private static final String CPF_PACIENTE = "529.982.247-25";
    private static final String CPF_DIGITOS = "52998224725";
    private static final Endereco ENDERECO = Endereco.builder().cep("01310-100").logradouro("Avenida Paulista")
            .numero("1000").complemento("Sala 5").bairro("Bela Vista").cidade("São Paulo").estado("SP").build();

    @MockitoBean AsaasClinicaClient asaasClinica;
    @Autowired AsaasFinanceiroConexaoRepository conexaoRepository;
    @Autowired AsaasConfiguracaoFiscalRepository configuracaoRepository;
    @Autowired AsaasNotaFiscalRepository notaRepository;
    @Autowired AsaasCobrancaPacienteRepository cobrancaRepository;
    @Autowired AsaasPacienteVinculoRepository vinculoRepository;
    @Autowired AsaasFinanceiroWebhookEventoRepository eventoRepository;
    @Autowired ContaReceberRepository contaRepository;
    @Autowired PacienteRepository pacienteRepository;
    @Autowired CriptografiaAsaasFinanceiro cripto;
    @Autowired AsaasFinanceiroIndices indices;

    private Clinica clinica;
    private User dono;
    private Paciente paciente;
    private LocalDate hoje;
    private int invoices;

    @BeforeEach
    void preparar() {
        indices.criar();
        reset(asaasClinica);
        hoje = FusoBrasil.hoje();
        when(asaasClinica.buscarClientePorCpfCnpj(any(), anyString())).thenReturn(null);
        when(asaasClinica.criarCliente(any(), any())).thenAnswer(i -> "cus_" + UUID.randomUUID());
        when(asaasClinica.buscarNotasPorReferencia(any(), anyString())).thenReturn(List.of());
        when(asaasClinica.agendarNotaFiscal(any(), any())).thenAnswer(i -> {
            NovaNotaFiscal n = i.getArgument(1);
            return nota("inv_" + (++invoices) + "_" + UUID.randomUUID().toString().substring(0, 6), "SCHEDULED",
                    n.valor(), n.externalReference());
        });
        when(asaasClinica.autorizarNotaFiscal(any(), anyString())).thenAnswer(i -> autorizada(i.getArgument(1)));

        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), HOJE.plusDays(20));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        conectar(clinica);
        configurar(clinica, true);
        paciente = paciente(clinica, b -> {});
    }

    // ───────────── apoio ─────────────

    private void conectar(Clinica c) {
        conexaoRepository.save(AsaasFinanceiroConexao.builder().clinicaId(c.getId()).ambiente(AmbienteAsaasEnum.PRODUCAO)
                .apiKeyEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_API_KEY, CHAVE_ASAAS))
                .apiKeyUltimos4(CHAVE_ASAAS.substring(CHAVE_ASAAS.length() - 4)).webhookIdAsaas("wh_" + c.getId())
                .webhookTokenEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN, TOKEN_CLINICA))
                .syncStatus(SyncStatusAsaasEnum.ATIVO).conectadoEm(LocalDateTime.now().withNano(0)).build());
    }

    private void configurar(Clinica c, Boolean suportaCancelamento) {
        AsaasConfiguracaoFiscal config = configuracaoRepository.findByClinicaId(c.getId())
                .orElseGet(() -> AsaasConfiguracaoFiscal.builder().clinicaId(c.getId()).createdAt(LocalDateTime.now()).build());
        config.setServicoMunicipalId("3544");
        config.setServicoMunicipalNome("4.12 - Odontologia");
        config.setIss(new BigDecimal("2.5"));
        config.setReterIss(false);
        config.setDescricaoPadrao("Prestação de serviços odontológicos");
        config.setSuportaCancelamento(suportaCancelamento);
        config.setUpdatedAt(LocalDateTime.now());
        configuracaoRepository.save(config);
    }

    private Paciente paciente(Clinica c, java.util.function.Consumer<Paciente.PacienteBuilder> ajuste) {
        Paciente.PacienteBuilder b = Paciente.builder().clinicaId(c.getId()).nomeCompleto("Maria Souza").cpf(CPF_PACIENTE)
                .email("maria@exemplo.com").telefoneCelular("(11) 98765-4321").endereco(ENDERECO).ativo(true)
                .createdAt(LocalDateTime.now().minusDays(30)).updatedAt(LocalDateTime.now().minusDays(30));
        ajuste.accept(b);
        return pacienteRepository.save(b.build());
    }

    private ContaReceber conta(Paciente p, double total, double pago) {
        return contaRepository.save(ContaReceber.builder().clinicaId(p.getClinicaId()).pacienteId(p.getId())
                .descricao("Canal no dente 36 com pulpite irreversível").valorTotal(total).valorPago(pago)
                .formaPagamento(FormaPagamentoEnum.PIX).dataVencimento(hoje.plusDays(10))
                .status(pago >= total ? StatusFinanceiroEnum.PAGO : StatusFinanceiroEnum.PENDENTE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    /** Cobrança Asaas paga que deu a baixa na conta. */
    private AsaasCobrancaPaciente cobrancaPaga(ContaReceber conta, StatusCobrancaAsaasEnum status, String valorBaixado) {
        String pay = "pay_" + UUID.randomUUID().toString().substring(0, 8);
        return cobrancaRepository.save(AsaasCobrancaPaciente.builder().clinicaId(conta.getClinicaId())
                .contaReceberId(conta.getId()).pacienteId(conta.getPacienteId()).asaasPaymentId(pay)
                .asaasCustomerId("cus_cobranca").tipo(TipoCobrancaAsaasEnum.PIX).status(status).aberta(false)
                .valor(new BigDecimal(valorBaixado)).valorBaixado(new BigDecimal(valorBaixado))
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private static NotaFiscal nota(String id, String status, BigDecimal valor, String referencia) {
        return new NotaFiscal(id, status, null, null, null, valor, LocalDate.now(), null, null, null, null, null, null, referencia);
    }

    private static NotaFiscal autorizada(String id) {
        return new NotaFiscal(id, "AUTHORIZED", null, null, null, null, LocalDate.now(), "2026123", "ABC-9", "A", "77",
                "https://www.asaas.com/nfse/" + id + ".pdf", "https://www.asaas.com/nfse/" + id + ".xml", null);
    }

    private MockHttpServletResponse emitir(User ator, String contaId, Object valor) throws Exception {
        Map<String, Object> corpo = new HashMap<>();
        corpo.put("contaReceberId", contaId);
        if (valor != null) corpo.put("valor", valor);
        return chamar(HttpMethod.POST, NOTAS, ator, JSON.writeValueAsString(corpo));
    }

    private AsaasNotaFiscal notaDaConta(ContaReceber conta) {
        return notaRepository.findAll().stream().filter(n -> n.getContaReceberId().equals(conta.getId()))
                .reduce((a, b) -> b).orElseThrow();
    }

    private List<AsaasNotaFiscal> notasDaConta(ContaReceber conta) {
        return notaRepository.findAll().stream().filter(n -> n.getContaReceberId().equals(conta.getId())).toList();
    }

    private AsaasNotaFiscal reserva(ContaReceber conta, StatusNotaFiscalAsaasEnum status, LocalDateTime quando) {
        AsaasNotaFiscal n = AsaasNotaFiscal.builder().clinicaId(conta.getClinicaId()).contaReceberId(conta.getId())
                .pacienteId(conta.getPacienteId()).origem(OrigemNotaFiscalAsaasEnum.AVULSA).valor(new BigDecimal("200.00"))
                .dataCompetencia(hoje).createdAt(quando).updatedAt(quando).build();
        n.mudarStatus(status);
        return notaRepository.save(n);
    }

    private MockHttpServletResponse evento(String corpo) throws Exception {
        MockHttpServletResponse r = mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/" + clinica.getId())
                .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", TOKEN_CLINICA).content(corpo)
                .with(req -> {
                    req.setRemoteAddr("10.78." + (clinica.getId().hashCode() & 0xff) + ".1");
                    return req;
                })).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private String invoice(String eventId, String tipo, String invoiceId, String status, String referencia, String descricao)
            throws Exception {
        Map<String, Object> inv = new HashMap<>();
        inv.put("object", "invoice");
        inv.put("id", invoiceId);
        inv.put("status", status);
        inv.put("value", 200.0);
        inv.put("effectiveDate", hoje.toString());
        if (referencia != null) inv.put("externalReference", referencia);
        if (descricao != null) inv.put("statusDescription", descricao);
        if ("AUTHORIZED".equals(status)) {
            inv.put("number", "555");
            inv.put("pdfUrl", "https://www.asaas.com/nfse/" + invoiceId + ".pdf");
        }
        MockHttpServletResponse r = evento(JSON.writeValueAsString(Map.of("id", eventId, "event", tipo,
                "dateCreated", "2026-12-02 10:00:00", "invoice", inv)));
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return eventoRepository.findByClinicaIdAndEventId(clinica.getId(), eventId).orElseThrow().getResultado();
    }

    private String pagamentoEvento(String eventId, String tipo, AsaasCobrancaPaciente c, String status) throws Exception {
        return pagamentoEvento(eventId, tipo, c, status, "");
    }

    private String pagamentoEvento(String eventId, String tipo, AsaasCobrancaPaciente c, String status, String extra) throws Exception {
        String payment = "{\"object\":\"payment\",\"id\":\"" + c.getAsaasPaymentId() + "\",\"customer\":\"cus_cobranca\","
                + "\"billingType\":\"PIX\",\"status\":\"" + status + "\",\"value\":" + c.getValor()
                + ",\"dueDate\":\"2026-12-20\",\"externalReference\":\"" + c.getContaReceberId() + "\"" + extra + "}";
        MockHttpServletResponse r = evento(AssinaturaTestBase.evento(eventId, tipo, payment));
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return eventoRepository.findByClinicaIdAndEventId(clinica.getId(), eventId).orElseThrow().getResultado();
    }

    // ───────────── emissão vinculada e avulsa ─────────────

    @Test
    void vinculada_CobrancaRecebida_AgendaComOPagamentoEAutoriza() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasCobrancaPaciente c = cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "200.00");

        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertEquals("AUTORIZADA", j.get("status").asString());
        assertEquals("COBRANCA_ASAAS", j.get("origem").asString());
        assertEquals("2026123", j.get("numero").asString());
        assertTrue(j.get("pdfUrl").asString().endsWith(".pdf"));
        assertTrue(j.get("podeCancelar").asBoolean());
        assertEquals("U PROPRIETARIO", j.get("emitidaPorNome").asString());
        ArgumentCaptor<NovaNotaFiscal> nova = ArgumentCaptor.forClass(NovaNotaFiscal.class);
        verify(asaasClinica).agendarNotaFiscal(any(), nova.capture());
        assertEquals(c.getAsaasPaymentId(), nova.getValue().payment());
        assertNull(nova.getValue().customer());
        assertEquals(0, new BigDecimal("200.00").compareTo(nova.getValue().valor()));
        assertEquals("Prestação de serviços odontológicos", nova.getValue().descricao());
        assertEquals(j.get("id").asString(), nova.getValue().externalReference());
        assertEquals("3544", nova.getValue().servicoMunicipalId());
        assertNull(nova.getValue().servicoMunicipalCodigo());
        AsaasNotaFiscal salva = notaDaConta(conta);
        assertTrue(salva.getAtiva());
        assertEquals(c.getAsaasPaymentId(), salva.getAsaasPaymentId());
        verify(asaasClinica, never()).criarCliente(any(), any());
    }

    @Test
    void avulsa_RecebimentoManual_UsaOClienteDoVinculoESemPagamento() throws Exception {
        ContaReceber conta = conta(paciente, 300, 300);

        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals("AVULSA", json(r).get("origem").asString());
        ArgumentCaptor<NovaNotaFiscal> nova = ArgumentCaptor.forClass(NovaNotaFiscal.class);
        verify(asaasClinica).agendarNotaFiscal(any(), nova.capture());
        assertNull(nova.getValue().payment());
        AsaasPacienteVinculo v = vinculoRepository.findByClinicaIdAndPacienteId(clinica.getId(), paciente.getId()).orElseThrow();
        assertEquals(v.getAsaasCustomerId(), nova.getValue().customer());
        assertEquals(0, new BigDecimal("300.00").compareTo(nova.getValue().valor()));
        assertNotNull(v.getEnderecoSincronizadoEm(), "cliente criado já com o endereço do paciente");
        verify(asaasClinica, never()).atualizarCliente(any(), anyString(), any());
    }

    @Test
    void avulsa_RecebimentoManualMaisCobranca_CobreTudoSemPagamento() throws Exception {
        ContaReceber conta = conta(paciente, 300, 300);
        cobrancaPaga(conta, StatusCobrancaAsaasEnum.CONFIRMADA, "100.00");

        assertEquals(200, emitir(dono, conta.getId(), null).getStatus());

        ArgumentCaptor<NovaNotaFiscal> nova = ArgumentCaptor.forClass(NovaNotaFiscal.class);
        verify(asaasClinica).agendarNotaFiscal(any(), nova.capture());
        assertNull(nova.getValue().payment());
        assertEquals(0, new BigDecimal("300.00").compareTo(nova.getValue().valor()));
    }

    @Test
    void valorMaiorQueORecebido_400ApontandoOValor() throws Exception {
        ContaReceber conta = conta(paciente, 300, 150);

        MockHttpServletResponse r = emitir(dono, conta.getId(), 150.01);

        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals("O valor da nota não pode ser maior que o valor recebido (R$ 150,00).",
                json(r).get("mensagem").get("valor").asString());
        verify(asaasClinica, never()).agendarNotaFiscal(any(), any());
        assertTrue(notasDaConta(conta).isEmpty());
    }

    @Test
    void vinculada_ValorLimitadoAoQueACobrancaPagou() throws Exception {
        ContaReceber conta = conta(paciente, 300, 200);
        cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "200.00");

        erroNoCampoValor(emitir(dono, conta.getId(), 250), "200,00");

        MockHttpServletResponse ok = emitir(dono, conta.getId(), 120);
        assertEquals(200, ok.getStatus(), ok.getContentAsString());
        assertEquals(0, new BigDecimal("120.00").compareTo(notaDaConta(conta).getValor()));
    }

    private void erroNoCampoValor(MockHttpServletResponse r, String teto) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals("O valor da nota não pode ser maior que o valor recebido (R$ " + teto + ").",
                json(r).get("mensagem").get("valor").asString());
    }

    @Test
    void contaSemRecebimento_400() throws Exception {
        erro(emitir(dono, conta(paciente, 300, 0).getId(), null), 400,
                "Esta conta a receber ainda não tem valor recebido. A nota fiscal só pode ser emitida depois do pagamento.");
    }

    @Test
    void contaContestadaOuEstornada_SemNadaRecebidoDepois_BloqueiaAEmissao() throws Exception {
        ContaReceber contestada = conta(paciente, 200, 0);
        cobrancaPaga(contestada, StatusCobrancaAsaasEnum.CONTESTADA, "200.00");
        erro(emitir(dono, contestada.getId(), null), 409, "O pagamento desta conta foi contestado no cartão (chargeback). "
                + "A nota fiscal não pode ser emitida enquanto a contestação estiver em aberto.");

        ContaReceber estornada = conta(paciente, 200, 0);
        cobrancaPaga(estornada, StatusCobrancaAsaasEnum.ESTORNADA, "200.00");
        erro(emitir(dono, estornada.getId(), null), 409, "O pagamento desta conta pelo Asaas foi estornado. A nota fiscal não pode ser emitida.");

        verify(asaasClinica, never()).agendarNotaFiscal(any(), any());
    }

    /** Estorno antigo não trava a conta para sempre: paga de novo por outra cobrança, a nota sai vinculada à nova. */
    @Test
    void novaCobrancaPagaDepoisDeEstorno_EmiteVinculadaANova() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasCobrancaPaciente antiga = cobrancaPaga(conta, StatusCobrancaAsaasEnum.ESTORNADA, "200.00");
        antiga.setValorBaixado(null);
        cobrancaRepository.save(antiga);
        AsaasCobrancaPaciente nova = cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "200.00");

        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals("COBRANCA_ASAAS", json(r).get("origem").asString());
        assertEquals(nova.getAsaasPaymentId(), notaDaConta(conta).getAsaasPaymentId());
    }

    @Test
    void recebimentoManualDepoisDeChargeback_EmiteAvulsa() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasCobrancaPaciente contestada = cobrancaPaga(conta, StatusCobrancaAsaasEnum.CONTESTADA, "200.00");
        contestada.setValorBaixado(null);
        cobrancaRepository.save(contestada);

        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals("AVULSA", json(r).get("origem").asString());
        assertEquals(0, new BigDecimal("200.00").compareTo(notaDaConta(conta).getValor()));
    }

    private AsaasCobrancaPaciente cobrancaPendente(ContaReceber conta, String valor) {
        String pay = "pay_" + UUID.randomUUID().toString().substring(0, 8);
        return cobrancaRepository.save(AsaasCobrancaPaciente.builder().clinicaId(conta.getClinicaId())
                .contaReceberId(conta.getId()).pacienteId(conta.getPacienteId()).asaasPaymentId(pay)
                .asaasCustomerId("cus_cobranca").tipo(TipoCobrancaAsaasEnum.PIX).status(StatusCobrancaAsaasEnum.PENDENTE).aberta(true)
                .valor(new BigDecimal(valor)).vencimento(hoje.plusDays(10))
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    /** Estorno parcial pelo webhook: o valorBaixado já sai líquido, e a nota continua vinculada com o teto certo. */
    @Test
    void estornoParcial_TetoEOrigemCertos() throws Exception {
        for (String[] caso : new String[][]{{"30.00", "70,00", "70.00"}, {"60.00", "40,00", "40.00"}}) {
            ContaReceber conta = conta(paciente, 100, 0);
            AsaasCobrancaPaciente c = cobrancaPendente(conta, "100.00");
            String pago = ",\"paymentDate\":\"" + hoje + "\",\"clientPaymentDate\":\"" + hoje + "\"";
            assertEquals("PROCESSADO", pagamentoEvento("evt_rec_" + caso[0], "PAYMENT_RECEIVED", c, "RECEIVED", pago));
            assertEquals("PROCESSADO", pagamentoEvento("evt_parcial_" + caso[0], "PAYMENT_PARTIALLY_REFUNDED", c, "RECEIVED",
                    pago + ",\"refunds\":[{\"status\":\"DONE\",\"value\":" + caso[0] + "}]"));
            assertEquals(0, new BigDecimal(caso[2]).compareTo(cobrancaRepository.findById(c.getId()).orElseThrow().getValorBaixado()));

            JsonNode previa = json(get(NOTAS + "/conta/" + conta.getId(), dono));
            assertEquals("COBRANCA_ASAAS", previa.get("origem").asString(), "estorno de " + caso[0]);
            assertEquals(0, new BigDecimal(caso[2]).compareTo(previa.get("valorRecebido").decimalValue()));
            erroNoCampoValor(emitir(dono, conta.getId(), new BigDecimal(caso[2]).add(new BigDecimal("0.01"))), caso[1]);

            MockHttpServletResponse ok = emitir(dono, conta.getId(), null);
            assertEquals(200, ok.getStatus(), ok.getContentAsString());
            assertEquals("COBRANCA_ASAAS", json(ok).get("origem").asString());
            assertEquals(0, new BigDecimal(caso[2]).compareTo(notaDaConta(conta).getValor()));
            assertEquals(c.getAsaasPaymentId(), notaDaConta(conta).getAsaasPaymentId());
        }
    }

    @Test
    void semConfiguracaoFiscal_409() throws Exception {
        configuracaoRepository.findByClinicaId(clinica.getId()).ifPresent(configuracaoRepository::delete);
        erro(emitir(dono, conta(paciente, 200, 200).getId(), null), 409,
                "Configure os dados fiscais (serviço municipal, impostos e descrição) antes de emitir notas fiscais.");
    }

    @Test
    void descricaoComDadoClinico_400() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        MockHttpServletResponse r = chamar(HttpMethod.POST, NOTAS, dono, JSON.writeValueAsString(
                Map.of("contaReceberId", conta.getId(), "descricao", "Canal no dente 36")));
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertTrue(json(r).get("mensagem").get("descricao").asString().startsWith("A descrição da nota não pode citar procedimento"));
    }

    // ───────────── tomador ─────────────

    @Test
    void cpfInvalido_400AntesDeChamarOAsaas() throws Exception {
        Paciente semCpf = paciente(clinica, b -> b.cpf("123.456.789-00"));
        erro(emitir(dono, conta(semCpf, 200, 200).getId(), null), 400,
                "O CPF do paciente está vazio ou inválido. Corrija o cadastro do paciente para emitir a nota fiscal.");
        verify(asaasClinica, never()).agendarNotaFiscal(any(), any());
        verify(asaasClinica, never()).criarCliente(any(), any());
    }

    @Test
    void enderecoIncompleto_400ApontandoOsCampos() throws Exception {
        Paciente semNumero = paciente(clinica, b -> b.endereco(Endereco.builder().cep("01310-100").logradouro("Avenida Paulista")
                .cidade("São Paulo").estado("SP").build()));
        erro(emitir(dono, conta(semNumero, 200, 200).getId(), null), 400,
                "O endereço do paciente está incompleto (falta número e bairro). Corrija o cadastro do paciente para emitir a nota fiscal.");

        Paciente semEndereco = paciente(clinica, b -> b.endereco(null));
        erro(emitir(dono, conta(semEndereco, 200, 200).getId(), null), 400,
                "O endereço do paciente está incompleto (falta CEP, logradouro, número, bairro, cidade e estado). "
                        + "Corrija o cadastro do paciente para emitir a nota fiscal.");
        verify(asaasClinica, never()).agendarNotaFiscal(any(), any());
    }

    /** Cliente criado pelo Bokka antes da NFS-e (sem endereço): o endereço é enviado antes de agendar a nota. */
    @Test
    void clienteDoBokkaSemEndereco_SincronizaAntesDeEmitir() throws Exception {
        LocalDateTime conectado = conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getConectadoEm();
        vinculoRepository.save(AsaasPacienteVinculo.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .asaasCustomerId("cus_antigo").pagadorCpfCnpj(CPF_DIGITOS).criadoPeloBokka(true).conexaoDesde(conectado)
                .ultimaAtualizacaoCadastroEm(LocalDateTime.now()).createdAt(LocalDateTime.now()).build());

        assertEquals(200, emitir(dono, conta(paciente, 200, 200).getId(), null).getStatus());

        ArgumentCaptor<NovoCliente> enviado = ArgumentCaptor.forClass(NovoCliente.class);
        verify(asaasClinica).atualizarCliente(any(), eq("cus_antigo"), enviado.capture());
        assertEquals("01310100", enviado.getValue().endereco().cep().replaceAll("\\D", ""));
        assertNotNull(vinculoRepository.findByClinicaIdAndPacienteId(clinica.getId(), paciente.getId()).orElseThrow()
                .getEnderecoSincronizadoEm());

        // Segunda nota do mesmo paciente: o endereço já está em dia
        assertEquals(200, emitir(dono, conta(paciente, 100, 100).getId(), null).getStatus());
        verify(asaasClinica, times(1)).atualizarCliente(any(), anyString(), any());
    }

    /** Cliente que a clínica já tinha no Asaas: nunca sobrescrito; a recusa orienta a completar no painel. */
    @Test
    void clienteDaClinica_NuncaSobrescrito_RecusaOrientaOPainel() throws Exception {
        when(asaasClinica.buscarClientePorCpfCnpj(any(), eq(CPF_DIGITOS))).thenReturn("cus_da_clinica");
        doThrow(new AsaasClinicaApiException(400, "invalid_customer",
                List.of("O endereço do cliente está incompleto."))).when(asaasClinica).agendarNotaFiscal(any(), any());
        ContaReceber conta = conta(paciente, 200, 200);

        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(400, r.getStatus(), r.getContentAsString());
        String msg = json(r).get("mensagem").asString();
        assertTrue(msg.startsWith("O Asaas recusou a nota fiscal. O endereço do cliente está incompleto."), msg);
        assertTrue(msg.endsWith("Confira o CPF e o endereço completo do cliente no painel do Asaas."), msg);
        verify(asaasClinica, never()).atualizarCliente(any(), anyString(), any());
        assertTrue(notasDaConta(conta).isEmpty(), "recusa clara do Asaas libera a conta");
    }

    // ───────────── idempotência ─────────────

    @Test
    void cliqueDuplo_DevolveAMesmaNotaSemCriarOutra() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);

        String primeira = json(emitir(dono, conta.getId(), null)).get("id").asString();
        MockHttpServletResponse segunda = emitir(dono, conta.getId(), null);

        assertEquals(200, segunda.getStatus());
        assertEquals(primeira, json(segunda).get("id").asString());
        verify(asaasClinica, times(1)).agendarNotaFiscal(any(), any());
        assertEquals(1, notasDaConta(conta).size());
    }

    @Test
    void emissaoEmAndamento_409() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        reserva(conta, StatusNotaFiscalAsaasEnum.CRIANDO, LocalDateTime.now());

        erro(emitir(dono, conta.getId(), null), 409,
                "Já existe uma nota fiscal em processamento para esta conta. Aguarde alguns segundos e verifique novamente.");
        verify(asaasClinica, never()).agendarNotaFiscal(any(), any());
    }

    @Test
    void indiceUnico_BarraDuasNotasAtivasNaMesmaConta() {
        ContaReceber conta = conta(paciente, 200, 200);
        reserva(conta, StatusNotaFiscalAsaasEnum.AUTORIZADA, LocalDateTime.now());
        assertThrows(org.springframework.dao.DuplicateKeyException.class,
                () -> reserva(conta, StatusNotaFiscalAsaasEnum.CRIANDO, LocalDateTime.now()));
        // Nota com erro ou cancelada não conta
        reserva(conta(paciente, 200, 200), StatusNotaFiscalAsaasEnum.ERRO, LocalDateTime.now());
    }

    /** A resposta do POST se perdeu: a reserva fica INCERTA e a próxima tentativa adota a nota que o Asaas criou. */
    @Test
    void respostaPerdida_ReservaIncertaENotaOrfaAdotada() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).agendarNotaFiscal(any(), any());

        erro(emitir(dono, conta.getId(), null), 503, "O Asaas não respondeu. Tente novamente em alguns minutos.");
        AsaasNotaFiscal incerta = notaDaConta(conta);
        assertEquals(StatusNotaFiscalAsaasEnum.INCERTA, incerta.getStatus());
        assertTrue(incerta.getAtiva(), "a conta continua travada até confirmar que não há nota no Asaas");

        when(asaasClinica.buscarNotasPorReferencia(any(), eq(incerta.getId())))
                .thenReturn(List.of(nota("inv_orfa", "SCHEDULED", new BigDecimal("200.00"), incerta.getId())));
        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals(incerta.getId(), json(r).get("id").asString());
        assertEquals("AUTORIZADA", json(r).get("status").asString());
        assertEquals("inv_orfa", notaDaConta(conta).getAsaasInvoiceId());
        verify(asaasClinica, times(1)).agendarNotaFiscal(any(), any());
        verify(asaasClinica).autorizarNotaFiscal(any(), eq("inv_orfa"));
        assertEquals(1, notasDaConta(conta).size());
    }

    @Test
    void reservaIncertaSemNadaNoAsaas_CriaComAMesmaReferencia() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasNotaFiscal incerta = reserva(conta, StatusNotaFiscalAsaasEnum.INCERTA, LocalDateTime.now().minusMinutes(5));

        assertEquals(200, emitir(dono, conta.getId(), null).getStatus());

        ArgumentCaptor<NovaNotaFiscal> nova = ArgumentCaptor.forClass(NovaNotaFiscal.class);
        verify(asaasClinica).agendarNotaFiscal(any(), nova.capture());
        assertEquals(incerta.getId(), nova.getValue().externalReference());
        verify(asaasClinica).buscarNotasPorReferencia(any(), eq(incerta.getId()));
    }

    @Test
    void webhookAdotaAReservaPelaReferencia() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasNotaFiscal incerta = reserva(conta, StatusNotaFiscalAsaasEnum.INCERTA, LocalDateTime.now());

        assertEquals("PROCESSADO", invoice("evt_adota", "INVOICE_AUTHORIZED", "inv_web", "AUTHORIZED", incerta.getId(), null));

        AsaasNotaFiscal n = notaRepository.findById(incerta.getId()).orElseThrow();
        assertEquals("inv_web", n.getAsaasInvoiceId());
        assertEquals(StatusNotaFiscalAsaasEnum.AUTORIZADA, n.getStatus());
        assertEquals("555", n.getNumero());
    }

    @Test
    void recusaDoAsaas_LiberaAContaEMostraOMotivoSemDocumento() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        doThrow(new AsaasClinicaApiException(400, "invalid",
                List.of("Tomador 529.982.247-25 com inscrição irregular."))).when(asaasClinica).agendarNotaFiscal(any(), any());

        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(400, r.getStatus());
        String msg = json(r).get("mensagem").asString();
        assertTrue(msg.startsWith("O Asaas recusou a nota fiscal. Tomador "), msg);
        assertFalse(msg.contains("529.982.247-25"), msg);
        assertTrue(notasDaConta(conta).isEmpty());
    }

    @Test
    void chaveSemPermissaoDeNotas_409SemDerrubarAConexao() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        doThrow(new AsaasClinicaApiException(403, "forbidden")).when(asaasClinica).agendarNotaFiscal(any(), any());

        erro(emitir(dono, conta.getId(), null), 409, "A chave de API conectada não tem permissão para emitir notas fiscais. "
                + "Crie no Asaas uma chave com permissão para notas fiscais e reconecte a conta.");

        assertEquals(SyncStatusAsaasEnum.ATIVO, conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getSyncStatus());
        assertTrue(notasDaConta(conta).isEmpty());
    }

    @Test
    void chaveRevogada_409EConexaoMarcada() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        doThrow(new AsaasClinicaApiException(401, "unauthorized")).when(asaasClinica).agendarNotaFiscal(any(), any());

        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(409, r.getStatus(), r.getContentAsString());
        assertEquals(SyncStatusAsaasEnum.ERRO_AUTH, conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getSyncStatus());
    }

    @Test
    void autorizacaoSemResposta_FicaAgendadaEAtualizarConclui() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        doThrow(new AsaasClinicaApiException(503, "")).when(asaasClinica).autorizarNotaFiscal(any(), anyString());

        MockHttpServletResponse r = emitir(dono, conta.getId(), null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals("AGENDADA", json(r).get("status").asString());
        assertEquals("A nota foi enviada ao Asaas e aguarda a prefeitura. Clique em Atualizar situação em alguns minutos.",
                json(r).get("aviso").asString());
        String id = json(r).get("id").asString();
        String inv = notaDaConta(conta).getAsaasInvoiceId();

        reset(asaasClinica);
        when(asaasClinica.consultarNotaFiscal(any(), eq(inv))).thenReturn(nota(inv, "SCHEDULED", new BigDecimal("200.00"), id));
        when(asaasClinica.autorizarNotaFiscal(any(), eq(inv))).thenReturn(autorizada(inv));
        MockHttpServletResponse atualizada = chamar(HttpMethod.POST, NOTAS + "/" + id + "/atualizar", dono, null);

        assertEquals(200, atualizada.getStatus(), atualizada.getContentAsString());
        assertEquals("AUTORIZADA", json(atualizada).get("status").asString());
    }

    @Test
    void atualizarReservaIncertaSemNotaNoAsaas_LiberaAConta() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasNotaFiscal incerta = reserva(conta, StatusNotaFiscalAsaasEnum.INCERTA, LocalDateTime.now());

        erro(chamar(HttpMethod.POST, NOTAS + "/" + incerta.getId() + "/atualizar", dono, null), 409,
                "A nota fiscal não chegou a ser criada no Asaas. Emita a nota novamente.");
        assertTrue(notasDaConta(conta).isEmpty());
    }

    // ───────────── cancelamento ─────────────

    @Test
    void cancelamentoPermitido_FicaCancelandoEOWebhookConclui() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();
        String inv = notaDaConta(conta).getAsaasInvoiceId();
        when(asaasClinica.cancelarNotaFiscal(any(), eq(inv))).thenReturn(nota(inv, "PROCESSING_CANCELLATION", null, id));

        MockHttpServletResponse r = chamar(HttpMethod.POST, NOTAS + "/" + id + "/cancelar", dono, null);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertEquals("CANCELANDO", json(r).get("status").asString());
        assertEquals("U PROPRIETARIO", json(r).get("canceladaPorNome").asString());
        assertFalse(json(r).get("podeCancelar").asBoolean());

        assertEquals("PROCESSADO", invoice("evt_cancelada", "INVOICE_CANCELED", inv, "CANCELED", id, null));
        AsaasNotaFiscal n = notaRepository.findById(id).orElseThrow();
        assertEquals(StatusNotaFiscalAsaasEnum.CANCELADA, n.getStatus());
        assertFalse(n.getAtiva());

        // Cancelada libera outra nota para a conta
        assertEquals(200, emitir(dono, conta.getId(), null).getStatus());
        assertEquals(2, notasDaConta(conta).size());
    }

    @Test
    void municipioSemCancelamentoPelaApi_409() throws Exception {
        configurar(clinica, false);
        ContaReceber conta = conta(paciente, 200, 200);
        JsonNode emitida = json(emitir(dono, conta.getId(), null));
        assertFalse(emitida.get("podeCancelar").asBoolean());

        erro(chamar(HttpMethod.POST, NOTAS + "/" + emitida.get("id").asString() + "/cancelar", dono, null), 409,
                "A prefeitura do município não permite cancelar a nota fiscal pelo Asaas. Faça o cancelamento no portal da prefeitura.");
        verify(asaasClinica, never()).cancelarNotaFiscal(any(), anyString());
    }

    @Test
    void cancelarNotaNaoAutorizada_409() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasNotaFiscal agendada = reserva(conta, StatusNotaFiscalAsaasEnum.AGENDADA, LocalDateTime.now());
        erro(chamar(HttpMethod.POST, NOTAS + "/" + agendada.getId() + "/cancelar", dono, null), 409,
                "Só uma nota fiscal autorizada pode ser cancelada.");
    }

    @Test
    void cancelamentoNegadoPelaPrefeitura_NotaContinuaValendo() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();
        String inv = notaDaConta(conta).getAsaasInvoiceId();
        when(asaasClinica.cancelarNotaFiscal(any(), eq(inv))).thenReturn(nota(inv, "PROCESSING_CANCELLATION", null, id));
        chamar(HttpMethod.POST, NOTAS + "/" + id + "/cancelar", dono, null);

        assertEquals("PROCESSADO", invoice("evt_negado", "INVOICE_CANCELLATION_DENIED", inv, "CANCELLATION_DENIED", id,
                "Prazo de cancelamento encerrado."));

        AsaasNotaFiscal n = notaRepository.findById(id).orElseThrow();
        assertEquals(StatusNotaFiscalAsaasEnum.CANCELAMENTO_RECUSADO, n.getStatus());
        assertTrue(n.getAtiva());
        assertEquals("Prazo de cancelamento encerrado.", n.getMensagemPrefeitura());
    }

    // ───────────── webhook ─────────────

    @Test
    void webhook_ReentregaEForaDeOrdem() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        when(asaasClinica.autorizarNotaFiscal(any(), anyString())).thenAnswer(i -> nota(i.getArgument(1), "SYNCHRONIZED", null, null));
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();
        String inv = notaDaConta(conta).getAsaasInvoiceId();
        assertEquals(StatusNotaFiscalAsaasEnum.SINCRONIZADA, notaDaConta(conta).getStatus());

        assertEquals("PROCESSADO", invoice("evt_aut", "INVOICE_AUTHORIZED", inv, "AUTHORIZED", id, null));
        // Reentrega do mesmo evento: nada muda
        invoice("evt_aut", "INVOICE_AUTHORIZED", inv, "AUTHORIZED", id, null);
        assertEquals(1, eventoRepository.findAll().stream().filter(e -> "evt_aut".equals(e.getEventId())).count());
        // Eventos atrasados não fazem a nota voltar atrás
        assertEquals("IGNORADO_FORA_DE_ORDEM", invoice("evt_criada", "INVOICE_CREATED", inv, "SCHEDULED", id, null));
        assertEquals("IGNORADO_FORA_DE_ORDEM", invoice("evt_sinc", "INVOICE_SYNCHRONIZED", inv, "SYNCHRONIZED", id, null));
        assertEquals("IGNORADO_FORA_DE_ORDEM", invoice("evt_erro", "INVOICE_ERROR", inv, "ERROR", id, null));

        AsaasNotaFiscal n = notaRepository.findById(id).orElseThrow();
        assertEquals(StatusNotaFiscalAsaasEnum.AUTORIZADA, n.getStatus());
        assertEquals("555", n.getNumero());
        assertEquals("INVOICE_AUTHORIZED", n.getUltimoEventoAsaas());
        assertEquals(inv, eventoRepository.findByClinicaIdAndEventId(clinica.getId(), "evt_aut").orElseThrow().getAsaasInvoiceId());
    }

    @Test
    void webhook_ErroLiberaAContaEGuardaAMensagemSemDocumento() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        when(asaasClinica.autorizarNotaFiscal(any(), anyString())).thenAnswer(i -> nota(i.getArgument(1), "SYNCHRONIZED", null, null));
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();
        String inv = notaDaConta(conta).getAsaasInvoiceId();

        assertEquals("PROCESSADO", invoice("evt_erro", "INVOICE_ERROR", inv, "ERROR", id,
                "CPF do tomador 529.982.247-25 inválido na prefeitura."));

        AsaasNotaFiscal n = notaRepository.findById(id).orElseThrow();
        assertEquals(StatusNotaFiscalAsaasEnum.ERRO, n.getStatus());
        assertFalse(n.getAtiva());
        assertFalse(n.getMensagemPrefeitura().contains("529.982.247-25"));
        assertTrue(n.getMensagemPrefeitura().startsWith("CPF do tomador"));
        assertEquals(200, emitir(dono, conta.getId(), null).getStatus(), "nota com erro libera outra emissão");
    }

    @Test
    void webhook_NotaDesconhecida_Ignorada() throws Exception {
        assertEquals("IGNORADO_NOTA_DESCONHECIDA", invoice("evt_painel", "INVOICE_AUTHORIZED", "inv_do_painel", "AUTHORIZED", null, null));
    }

    // ───────────── alerta de estorno e chargeback ─────────────

    @Test
    void estornoTotalDepoisDaNota_AlertaSemCancelar() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasCobrancaPaciente c = cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "200.00");
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();

        assertEquals("PROCESSADO", pagamentoEvento("evt_estorno", "PAYMENT_REFUNDED", c, "REFUNDED"));

        AsaasNotaFiscal n = notaRepository.findById(id).orElseThrow();
        assertEquals(StatusNotaFiscalAsaasEnum.AUTORIZADA, n.getStatus(), "a nota nunca é cancelada sozinha");
        assertEquals(AsaasNotaFiscal.Alerta.ESTORNO, n.getAlerta());
        JsonNode j = json(get(NOTAS + "/" + id, dono));
        assertEquals("ESTORNO", j.get("alerta").asString());
        assertEquals("O pagamento desta conta foi estornado depois da emissão da nota. Avalie se a nota deve ser cancelada.",
                j.get("alertaMensagem").asString());
        verify(asaasClinica, never()).cancelarNotaFiscal(any(), anyString());
    }

    @Test
    void chargebackDepoisDaNota_Alerta() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasCobrancaPaciente c = cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "200.00");
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();

        assertEquals("PROCESSADO", pagamentoEvento("evt_cb", "PAYMENT_CHARGEBACK_REQUESTED", c, "CHARGEBACK_REQUESTED"));

        assertEquals(AsaasNotaFiscal.Alerta.CHARGEBACK, notaRepository.findById(id).orElseThrow().getAlerta());
        assertEquals(StatusNotaFiscalAsaasEnum.AUTORIZADA, notaRepository.findById(id).orElseThrow().getStatus());
    }

    /** pay_1 contestada antes; a nota é da pay_2. pay_1 virar estornada depois não diz respeito à nota. */
    @Test
    void cobrancaAntigaContestadaViraEstornada_NaoAlertaANotaDeOutraCobranca() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasCobrancaPaciente pay1 = cobrancaPaga(conta, StatusCobrancaAsaasEnum.CONTESTADA, "200.00");
        pay1.setValorBaixado(null);
        cobrancaRepository.save(pay1);
        AsaasCobrancaPaciente pay2 = cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "200.00");
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();
        assertEquals(pay2.getAsaasPaymentId(), notaRepository.findById(id).orElseThrow().getAsaasPaymentId());
        assertNull(notaRepository.findById(id).orElseThrow().getAlerta(), "a contestação antiga não alerta na autorização");

        assertEquals("PROCESSADO", pagamentoEvento("evt_pay1_estorno", "PAYMENT_REFUNDED", pay1, "REFUNDED"));
        assertEquals("IGNORADO_FORA_DE_ORDEM", pagamentoEvento("evt_pay1_cb", "PAYMENT_CHARGEBACK_DISPUTE", pay1, "CHARGEBACK_DISPUTE"));

        assertNull(notaRepository.findById(id).orElseThrow().getAlerta());
    }

    /** Avulsa: alerta só quando o desfeito deixa a conta abaixo do valor da nota. */
    @Test
    void avulsa_AlertaSoQuandoOPagamentoDesfeitoTiraOQueANotaCobre() throws Exception {
        ContaReceber conta = conta(paciente, 400, 200);
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();
        assertEquals(OrigemNotaFiscalAsaasEnum.AVULSA, notaRepository.findById(id).orElseThrow().getOrigem());

        // Pagamento que entrou depois da nota e foi estornado: a conta volta a 200, a nota continua coberta
        AsaasCobrancaPaciente depois = cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "100.00");
        conta.setValorPago(300.0);
        contaRepository.save(conta);
        pagamentoEvento("evt_depois", "PAYMENT_REFUNDED", depois, "REFUNDED");
        assertEquals(200.0, contaRepository.findById(conta.getId()).orElseThrow().getValorPago(), 0.001);
        assertNull(notaRepository.findById(id).orElseThrow().getAlerta());

        // Chargeback de um pagamento que compunha os 200 da nota: a conta cai para 100
        AsaasCobrancaPaciente coberto = cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "100.00");
        pagamentoEvento("evt_coberto", "PAYMENT_CHARGEBACK_REQUESTED", coberto, "CHARGEBACK_REQUESTED");
        assertEquals(AsaasNotaFiscal.Alerta.CHARGEBACK, notaRepository.findById(id).orElseThrow().getAlerta());
    }

    @Test
    void estornoSemNotaAutorizada_NaoAlerta() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        AsaasCobrancaPaciente c = cobrancaPaga(conta, StatusCobrancaAsaasEnum.RECEBIDA, "200.00");
        AsaasNotaFiscal agendada = reserva(conta, StatusNotaFiscalAsaasEnum.AGENDADA, LocalDateTime.now());

        pagamentoEvento("evt_estorno2", "PAYMENT_REFUNDED", c, "REFUNDED");

        assertNull(notaRepository.findById(agendada.getId()).orElseThrow().getAlerta());
    }

    // ───────────── consultas ─────────────

    @Test
    void notasDaConta_EListagemPorPacienteEPeriodo() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        emitir(dono, conta.getId(), null);
        Paciente outro = paciente(clinica, b -> b.nomeCompleto("João Lima").cpf("111.444.777-35"));
        emitir(dono, conta(outro, 80, 80).getId(), null);

        JsonNode daConta = json(get(NOTAS + "/conta/" + conta.getId(), dono));
        assertEquals(1, daConta.get("notas").size());
        assertEquals(0, new BigDecimal("200.00").compareTo(daConta.get("valorRecebido").decimalValue()));

        JsonNode doPaciente = json(get(NOTAS + "?pacienteId=" + paciente.getId(), dono));
        assertEquals(1, doPaciente.get("total").asLong());
        assertEquals(2, json(get(NOTAS + "?de=" + hoje + "&ate=" + hoje, dono)).get("total").asLong());
        assertEquals(0, json(get(NOTAS + "?de=" + hoje.plusDays(1), dono)).get("total").asLong());
        MockHttpServletResponse invertido = get(NOTAS + "?de=" + hoje + "&ate=" + hoje.minusDays(1), dono);
        assertEquals(400, invertido.getStatus());
        assertEquals(400, get(NOTAS + "?pagina=10001", dono).getStatus());
        assertEquals(200, get(NOTAS + "?pagina=10000", dono).getStatus());
    }

    // ───────────── aptidão para quem emite ─────────────

    private static final String AVISO_INDISPONIVEL = "A emissão de notas fiscais ainda não está liberada para o consultório. "
            + "Peça ao proprietário ou sócio para concluir a configuração fiscal.";
    private static final String AVISO_SEM_RESPOSTA = "Não foi possível confirmar no Asaas se o consultório está apto a emitir "
            + "notas fiscais. Tente novamente em alguns minutos.";

    private void asaasApto() {
        when(asaasClinica.informacoesFiscais(any())).thenReturn(new AsaasClinicaClient.InformacoesFiscais("ME_EPP", true, true, true));
        when(asaasClinica.opcoesMunicipais(any())).thenReturn(
                new AsaasClinicaClient.OpcoesMunicipais("CERTIFICATE", true, false, "Informe o código."));
    }

    @Test
    void aptidao_FinanceiroApto_SemChamarOAsaasACadaConta() throws Exception {
        asaasApto();
        User financeiro = usuario(clinica, RoleEnum.FINANCEIRO);
        ContaReceber conta = conta(paciente, 200, 200);

        MockHttpServletResponse r = get(NOTAS + "/conta/" + conta.getId(), financeiro);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertTrue(j.get("aptaParaEmitir").asBoolean());
        assertTrue(j.get("avisoEmissao").isNull());
        for (String campo : List.of("padroes", "iss", "servicoMunicipalId", "credencialPrefeituraEnviada", "tipoAutenticacao")) {
            assertFalse(j.has(campo), "dado da configuração exposto: " + campo);
        }
        assertEquals(403, get("/api/financeiro/asaas/fiscal", financeiro).getStatus(), "a situação completa continua só do gestor");

        for (int i = 0; i < 4; i++) {
            assertTrue(json(get(NOTAS + "/conta/" + conta(paciente, 50, 50).getId(), financeiro)).get("aptaParaEmitir").asBoolean());
        }
        verify(asaasClinica, times(1)).informacoesFiscais(any());
        verify(asaasClinica, times(1)).opcoesMunicipais(any());
    }

    @Test
    void aptidao_NaoApto_AvisoCurtoSemDadosDaConfiguracao() throws Exception {
        when(asaasClinica.informacoesFiscais(any())).thenReturn(null);
        when(asaasClinica.opcoesMunicipais(any())).thenReturn(
                new AsaasClinicaClient.OpcoesMunicipais("CERTIFICATE", true, false, "Informe o código."));
        User financeiro = usuario(clinica, RoleEnum.FINANCEIRO);

        JsonNode j = json(get(NOTAS + "/conta/" + conta(paciente, 200, 200).getId(), financeiro));

        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertEquals(AVISO_INDISPONIVEL, j.get("avisoEmissao").asString());
    }

    @Test
    void aptidao_AsaasFora_Nulo() throws Exception {
        doThrow(new AsaasClinicaApiException(503, "")).when(asaasClinica).informacoesFiscais(any());
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).opcoesMunicipais(any());
        User financeiro = usuario(clinica, RoleEnum.FINANCEIRO);

        MockHttpServletResponse r = get(NOTAS + "/conta/" + conta(paciente, 200, 200).getId(), financeiro);

        assertEquals(200, r.getStatus(), "Asaas fora não derruba a tela");
        assertTrue(json(r).get("aptaParaEmitir").isNull());
        assertEquals(AVISO_SEM_RESPOSTA, json(r).get("avisoEmissao").asString());
    }

    @Test
    void aptidao_ContaPessoaFisica_AvisoDePessoaJuridica() throws Exception {
        when(asaasClinica.informacoesFiscais(any())).thenReturn(null);
        doThrow(new AsaasClinicaApiException(400, "invalid_person_type")).when(asaasClinica).opcoesMunicipais(any());

        JsonNode j = json(get(NOTAS + "/conta/" + conta(paciente, 200, 200).getId(), usuario(clinica, RoleEnum.FINANCEIRO)));

        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertEquals("A emissão de notas fiscais exige uma conta Asaas de pessoa jurídica (CNPJ). A conta conectada é de "
                + "pessoa física.", j.get("avisoEmissao").asString());
    }

    @Test
    void aptidao_SemConexao_NaoApto() throws Exception {
        conexaoRepository.findByClinicaId(clinica.getId()).ifPresent(conexaoRepository::delete);
        JsonNode j = json(get(NOTAS + "/conta/" + conta(paciente, 200, 200).getId(), usuario(clinica, RoleEnum.FINANCEIRO)));
        assertFalse(j.get("aptaParaEmitir").asBoolean());
        assertEquals(AVISO_INDISPONIVEL, j.get("avisoEmissao").asString());
    }

    @Test
    void aptidao_PlanoStart_403() throws Exception {
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(20));
        MockHttpServletResponse r = get(NOTAS + "/conta/qualquer", usuario(start, RoleEnum.FINANCEIRO));
        assertEquals(403, r.getStatus());
        assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
    }

    /** Cache por clínica: a apta não contamina a outra, e salvar os padrões libera na hora. */
    @Test
    void aptidao_IsoladaPorClinica_ESalvarPadroesAtualiza() throws Exception {
        asaasApto();
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(20));
        conectar(outra);
        Paciente daOutra = paciente(outra, b -> {});
        User financeiroOutra = usuario(outra, RoleEnum.FINANCEIRO);

        assertTrue(json(get(NOTAS + "/conta/" + conta(paciente, 200, 200).getId(), usuario(clinica, RoleEnum.FINANCEIRO)))
                .get("aptaParaEmitir").asBoolean());
        JsonNode daOutraAntes = json(get(NOTAS + "/conta/" + conta(daOutra, 200, 200).getId(), financeiroOutra));
        assertFalse(daOutraAntes.get("aptaParaEmitir").asBoolean(), "a outra clínica não tem padrões fiscais");

        Map<String, Object> padroes = new HashMap<>();
        padroes.put("servicoMunicipalId", "3544");
        padroes.put("servicoMunicipalNome", "4.12 - Odontologia");
        padroes.put("iss", 2.5);
        padroes.put("reterIss", false);
        padroes.put("descricaoPadrao", "Prestação de serviços odontológicos");
        assertEquals(200, chamar(HttpMethod.PUT, "/api/financeiro/asaas/fiscal", usuario(outra, RoleEnum.PROPRIETARIO),
                JSON.writeValueAsString(padroes)).getStatus());

        assertTrue(json(get(NOTAS + "/conta/" + conta(daOutra, 90, 90).getId(), financeiroOutra)).get("aptaParaEmitir").asBoolean());
    }

    // ───────────── revisão da Fase 4 ─────────────

    private void asaasConecta() {
        when(asaasClinica.statusConta(any())).thenReturn(new AsaasClinicaClient.StatusConta("APPROVED", "APPROVED", "APPROVED", "APPROVED"));
        when(asaasClinica.dadosComerciais(any())).thenReturn(new AsaasClinicaClient.DadosComerciais("Sorriso Ltda", "fin@sorriso.com"));
        when(asaasClinica.criarWebhook(any(), any())).thenReturn("wh_novo");
    }

    private Boolean apta(User ator, ContaReceber conta) throws Exception {
        JsonNode j = json(get(NOTAS + "/conta/" + conta.getId(), ator));
        return j.get("aptaParaEmitir").isNull() ? null : j.get("aptaParaEmitir").asBoolean();
    }

    /** Desconectar e conectar de novo apagam a aptidão guardada: a tela não fica com o valor velho por 5 minutos. */
    @Test
    void aptidao_DesconectarEReconectar_Invalidam() throws Exception {
        asaasApto();
        asaasConecta();
        User financeiro = usuario(clinica, RoleEnum.FINANCEIRO);
        ContaReceber conta = conta(paciente, 200, 200);
        assertEquals(Boolean.TRUE, apta(financeiro, conta));

        assertEquals(200, chamar(HttpMethod.POST, "/api/financeiro/asaas/desconectar", dono, null).getStatus());
        assertEquals(Boolean.FALSE, apta(financeiro, conta));

        MockHttpServletResponse conectou = chamar(HttpMethod.POST, "/api/financeiro/asaas/conectar", dono,
                JSON.writeValueAsString(Map.of("apiKey", CHAVE_ASAAS)));
        assertEquals(200, conectou.getStatus(), conectou.getContentAsString());
        assertEquals(Boolean.TRUE, apta(financeiro, conta));
    }

    @Test
    void aptidao_ChaveRecusada_Invalida() throws Exception {
        asaasApto();
        User financeiro = usuario(clinica, RoleEnum.FINANCEIRO);
        ContaReceber conta = conta(paciente, 200, 200);
        assertEquals(Boolean.TRUE, apta(financeiro, conta));

        doThrow(new AsaasClinicaApiException(401, "unauthorized")).when(asaasClinica).agendarNotaFiscal(any(), any());
        assertEquals(409, emitir(dono, conta(paciente, 80, 80).getId(), null).getStatus());

        assertEquals(Boolean.FALSE, apta(financeiro, conta), "chave marcada ERRO_AUTH apaga a aptidão guardada");
    }

    /** Conta com nota em andamento (polling de 15 s) ou bloqueada: nem consulta a aptidão. */
    @Test
    void aptidao_ContaComNotaAtivaOuBloqueada_NaoChamaOAsaas() throws Exception {
        asaasApto();
        ContaReceber comNota = conta(paciente, 200, 200);
        reserva(comNota, StatusNotaFiscalAsaasEnum.SINCRONIZADA, LocalDateTime.now());
        ContaReceber semRecebimento = conta(paciente, 200, 0);
        User financeiro = usuario(clinica, RoleEnum.FINANCEIRO);

        for (int i = 0; i < 3; i++) {
            JsonNode j = json(get(NOTAS + "/conta/" + comNota.getId(), financeiro));
            assertTrue(j.get("aptaParaEmitir").isNull());
            assertTrue(j.get("avisoEmissao").isNull());
        }
        JsonNode bloqueada = json(get(NOTAS + "/conta/" + semRecebimento.getId(), financeiro));
        assertTrue(bloqueada.get("aptaParaEmitir").isNull());
        assertTrue(bloqueada.get("avisoEmissao").isNull());
        assertFalse(bloqueada.get("bloqueio").isNull());

        verify(asaasClinica, never()).informacoesFiscais(any());
        verify(asaasClinica, never()).opcoesMunicipais(any());
    }

    @Test
    void descricaoPadrao_DaClinicaOuOTextoPadrao() throws Exception {
        AsaasConfiguracaoFiscal config = configuracaoRepository.findByClinicaId(clinica.getId()).orElseThrow();
        config.setDescricaoPadrao("Serviços de odontologia");
        configuracaoRepository.save(config);
        ContaReceber conta = conta(paciente, 200, 0);
        assertEquals("Serviços de odontologia", json(get(NOTAS + "/conta/" + conta.getId(), dono)).get("descricaoPadrao").asString());

        configuracaoRepository.delete(configuracaoRepository.findByClinicaId(clinica.getId()).orElseThrow());
        assertEquals("Prestação de serviços odontológicos",
                json(get(NOTAS + "/conta/" + conta.getId(), dono)).get("descricaoPadrao").asString());
    }

    /** Selo da lista de contas: uma nota por conta (a ativa, senão a mais recente), só da clínica, com teto de 200. */
    @Test
    void porVariasContas_UmaNotaPorContaSoDaClinica() throws Exception {
        LocalDateTime agora = LocalDateTime.now();
        ContaReceber comAtiva = conta(paciente, 200, 200);
        reserva(comAtiva, StatusNotaFiscalAsaasEnum.CANCELADA, agora.minusDays(2));
        AsaasNotaFiscal ativa = reserva(comAtiva, StatusNotaFiscalAsaasEnum.AUTORIZADA, agora.minusDays(3));
        reserva(comAtiva, StatusNotaFiscalAsaasEnum.ERRO, agora.minusDays(1));
        ContaReceber semAtiva = conta(paciente, 100, 100);
        reserva(semAtiva, StatusNotaFiscalAsaasEnum.ERRO, agora.minusDays(5));
        AsaasNotaFiscal recente = reserva(semAtiva, StatusNotaFiscalAsaasEnum.CANCELADA, agora.minusDays(4));
        ContaReceber semNota = conta(paciente, 50, 50);

        Clinica outra = clinica();
        ContaReceber daOutra = conta(paciente(outra, b -> {}), 70, 70);
        reserva(daOutra, StatusNotaFiscalAsaasEnum.AUTORIZADA, agora);

        String ids = String.join(",", comAtiva.getId(), " " + semAtiva.getId() + " ", semNota.getId(), daOutra.getId(), comAtiva.getId());
        MockHttpServletResponse r = get(NOTAS + "?contaReceberIds=" + ids, dono);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertEquals(2, j.get("total").asLong());
        assertEquals(2, j.get("notas").size());
        Map<String, String> porConta = new HashMap<>();
        j.get("notas").forEach(n -> porConta.put(n.get("contaReceberId").asString(), n.get("id").asString()));
        assertEquals(ativa.getId(), porConta.get(comAtiva.getId()));
        assertEquals(recente.getId(), porConta.get(semAtiva.getId()));
        assertFalse(porConta.containsKey(daOutra.getId()), "nota de outra clínica nunca aparece");

        String duzentosEUm = String.join(",", java.util.stream.IntStream.range(0, 201).mapToObj(i -> "c" + i).toList());
        MockHttpServletResponse teto = get(NOTAS + "?contaReceberIds=" + duzentosEUm, dono);
        assertEquals(400, teto.getStatus());
        assertEquals("Informe no máximo 200 contas.", json(teto).get("mensagem").get("contaReceberIds").asString());
        String duzentos = String.join(",", java.util.stream.IntStream.range(0, 200).mapToObj(i -> "c" + i).toList());
        assertEquals(200, get(NOTAS + "?contaReceberIds=" + duzentos, dono).getStatus());

        MockHttpServletResponse misturado = get(NOTAS + "?contaReceberIds=" + comAtiva.getId() + "&pacienteId=" + paciente.getId(), dono);
        assertEquals(400, misturado.getStatus());
        assertEquals(400, get(NOTAS + "?contaReceberIds=,,", dono).getStatus());
    }

    // ───────────── isolamento, permissão e plano ─────────────

    @Test
    void notaEContaDeOutraClinica_404() throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(20));
        conectar(outra);
        configurar(outra, true);
        User intruso = usuario(outra, RoleEnum.PROPRIETARIO);

        erro(get(NOTAS + "/" + id, intruso), 404, "Nota fiscal não encontrada.");
        erro(chamar(HttpMethod.POST, NOTAS + "/" + id + "/cancelar", intruso, null), 404, "Nota fiscal não encontrada.");
        erro(chamar(HttpMethod.POST, NOTAS + "/" + id + "/atualizar", intruso, null), 404, "Nota fiscal não encontrada.");
        erro(get(NOTAS + "/conta/" + conta.getId(), intruso), 404, "Conta a receber não encontrada.");
        erro(emitir(intruso, conta.getId(), null), 404, "Conta a receber não encontrada.");
        assertEquals(0, json(get(NOTAS + "?pacienteId=" + paciente.getId(), intruso)).get("total").asLong());
        verify(asaasClinica, times(1)).agendarNotaFiscal(any(), any());
    }

    @Test
    void semPermissaoDeEmitir_403() throws Exception {
        EnumSet<PermissaoEnum> semNota = EnumSet.complementOf(EnumSet.of(PermissaoEnum.EMITIR_NOTA_FISCAL));
        User financeiro = userRepository.save(User.builder().name("Fin").email(UUID.randomUUID() + "@teste.com").password("x")
                .clinicaId(clinica.getId()).role(RoleEnum.FINANCEIRO).permissoes(semNota).ativo(true).build());

        MockHttpServletResponse r = emitir(financeiro, conta(paciente, 200, 200).getId(), null);

        assertEquals(403, r.getStatus());
        assertEquals(403, get(NOTAS, financeiro).getStatus());
        verify(asaasClinica, never()).agendarNotaFiscal(any(), any());
    }

    @Test
    void planoStart_403ForaDoPlano() throws Exception {
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(20));
        User donoStart = usuario(start, RoleEnum.PROPRIETARIO);

        MockHttpServletResponse r = emitir(donoStart, "qualquer", null);

        assertEquals(403, r.getStatus(), r.getContentAsString());
        assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
        assertEquals("A emissão de notas fiscais pelo Asaas faz parte do plano Pro. Mude de plano para usar este recurso.",
                json(r).get("mensagem").asString());
        assertEquals(403, get(NOTAS, donoStart).getStatus());
    }

    // ───────────── LGPD ─────────────

    @Test
    void nadaDePessoalNoLog(CapturedOutput saida) throws Exception {
        ContaReceber conta = conta(paciente, 200, 200);
        when(asaasClinica.autorizarNotaFiscal(any(), anyString())).thenAnswer(i -> nota(i.getArgument(1), "SYNCHRONIZED", null, null));
        String id = json(emitir(dono, conta.getId(), null)).get("id").asString();
        String inv = notaDaConta(conta).getAsaasInvoiceId();
        invoice("evt_log", "INVOICE_ERROR", inv, "ERROR", id, "Tomador Maria Souza CPF 529.982.247-25 recusado.");
        ContaReceber recusada = conta(paciente, 90, 90);
        doThrow(new AsaasClinicaApiException(400, "invalid",
                List.of("Endereço Avenida Paulista 1000 inválido para 529.982.247-25."))).when(asaasClinica).agendarNotaFiscal(any(), any());
        emitir(dono, recusada.getId(), null);

        String log = saida.getAll();
        for (String proibido : List.of(CPF_PACIENTE, CPF_DIGITOS, "Avenida Paulista", "Bela Vista", "01310", CHAVE_ASAAS,
                TOKEN_CLINICA, "Maria Souza", "recusado.")) {
            assertFalse(log.contains(proibido), "vazou no log: " + proibido);
        }
    }
}
