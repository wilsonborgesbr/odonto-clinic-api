package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaApiException;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovaCobranca;
import com.example.demo.asaasfinanceiro.AsaasFinanceiroIndices;
import com.example.demo.asaasfinanceiro.CriptografiaAsaasFinanceiro;
import com.example.demo.asaasfinanceiro.SaldoAsaasService;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.SyncStatusAsaasEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaPacienteRepository;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.repository.ProcedimentoRepository;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.LinkedHashMap;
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
 * Base da tela de caixa: saldo da conta Asaas da clínica (guardado, fail-soft, só dono e sócio), versão do financeiro
 * para o polling e valor líquido (depois da taxa do Asaas) em cada recebimento.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_caixa_financeiro",
        "asaas-financeiro.encryption-key=" + AsaasFinanceiroIntegracaoTest.CHAVE_AES,
        "asaas-financeiro.webhook-base-url=https://api.bokka.test",
        "asaas-financeiro.ambiente=PRODUCAO",
        "asaas-financeiro.consulta-timeout-ms=2000"})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class CaixaFinanceiroIntegracaoTest extends AssinaturaTestBase {

    private static final String CHAVE_ASAAS = AsaasFinanceiroIntegracaoTest.CHAVE_ASAAS;
    private static final String TOKEN_CLINICA = "e".repeat(64);
    private static final String SALDO = "/api/financeiro/asaas/saldo";
    private static final String VERSAO = "/api/financeiro/versao";
    private static final String CONTAS = "/api/contas-receber";
    private static final Instant T0 = Instant.parse("2026-12-10T15:00:00Z");

    @MockitoBean AsaasClinicaClient asaasClinica;
    @Autowired AsaasFinanceiroConexaoRepository conexaoRepository;
    @Autowired AsaasCobrancaPacienteRepository cobrancaPacienteRepository;
    @Autowired ContaReceberRepository contaRepository;
    @Autowired PacienteRepository pacienteRepository;
    @Autowired ProcedimentoRepository procedimentoRepository;
    @Autowired CriptografiaAsaasFinanceiro cripto;
    @Autowired AsaasFinanceiroIndices indices;
    @Autowired SaldoAsaasService saldoService;

    private Clinica clinica;
    private User dono;
    private Paciente paciente;
    private LocalDate hoje;

    @BeforeEach
    void preparar() {
        indices.criar();
        reset(asaasClinica);
        hoje = FusoBrasil.hoje();
        when(asaasClinica.saldo(any())).thenReturn(new BigDecimal("1234.56"));
        when(asaasClinica.buscarClientePorCpfCnpj(any(), anyString())).thenReturn(null);
        when(asaasClinica.criarCliente(any(), any())).thenAnswer(i -> "cus_" + UUID.randomUUID());
        when(asaasClinica.criarCobranca(any(), any())).thenAnswer(i -> {
            NovaCobranca n = i.getArgument(1);
            String id = "pay_" + UUID.randomUUID().toString().substring(0, 12);
            return new AsaasClinicaClient.Cobranca(id, "PENDING", n.billingType(), n.valor(), null, n.vencimento(),
                    "https://www.asaas.com/i/" + id, null, n.externalReference(), false, null, null, null);
        });
        when(asaasClinica.pixQrCode(any(), anyString())).thenReturn(new AsaasClinicaClient.PixQrCode("iVBORw0KGgo=", "000201", null));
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
        relogioDoSaldo(Clock.systemUTC());
    }

    // ───────────── apoio ─────────────

    private void conectar(Clinica c) {
        conexaoRepository.save(AsaasFinanceiroConexao.builder().clinicaId(c.getId()).ambiente(AmbienteAsaasEnum.PRODUCAO)
                .apiKeyEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_API_KEY, CHAVE_ASAAS))
                .apiKeyUltimos4(CHAVE_ASAAS.substring(CHAVE_ASAAS.length() - 4)).webhookIdAsaas("wh_" + c.getId())
                .webhookTokenEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN, TOKEN_CLINICA))
                .syncStatus(SyncStatusAsaasEnum.ATIVO).conectadoEm(LocalDateTime.now().withNano(0)).build());
    }

    private void relogioDoSaldo(Clock relogio) {
        Object alvo = AopTestUtils.getTargetObject(saldoService);
        ReflectionTestUtils.setField(alvo, "relogio", relogio);
    }

    private void aos(Duration depois) {
        relogioDoSaldo(Clock.fixed(T0.plus(depois), ZoneOffset.UTC));
    }

    private JsonNode saldo(User ator) throws Exception {
        MockHttpServletResponse r = get(SALDO, ator);
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return json(r);
    }

    private long versao() throws Exception {
        MockHttpServletResponse r = get(VERSAO, dono);
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return json(r).get("versao").asLong();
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

    private Recebimento doAsaas(ContaReceber conta) {
        return recarregar(conta).getRecebimentos().stream()
                .filter(r -> r.getOrigem() == OrigemRecebimentoEnum.ASAAS).findFirst().orElseThrow();
    }

    private MockHttpServletResponse receber(ContaReceber conta, double valor) throws Exception {
        return chamar(HttpMethod.PATCH, CONTAS + "/" + conta.getId() + "/pagamento", dono,
                JSON.writeValueAsString(Map.of("valor", valor, "formaPagamento", "DINHEIRO")));
    }

    private String gerarPix(ContaReceber conta) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/financeiro/asaas/cobrancas", dono,
                JSON.writeValueAsString(Map.of("contaReceberId", conta.getId(), "tipo", "PIX")));
        assertEquals(200, r.getStatus(), r.getContentAsString());
        return cobrancaPacienteRepository.findByClinicaIdAndContaReceberIdAndAbertaTrue(clinica.getId(), conta.getId())
                .orElseThrow().getAsaasPaymentId();
    }

    private void webhook(Clinica c, String eventId, String tipo, String pagamento) throws Exception {
        MockHttpServletResponse r = mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/" + c.getId())
                .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", TOKEN_CLINICA)
                .content(AssinaturaTestBase.evento(eventId, tipo, pagamento))
                .with(req -> {
                    req.setRemoteAddr("10.77." + (c.getId().hashCode() & 0xff) + ".1");
                    return req;
                })).andReturn().getResponse();
        assertEquals(200, r.getStatus(), r.getContentAsString());
    }

    /** {@code liquido} null: o Asaas não mandou o netValue neste evento. */
    private static String pagamento(String id, String status, String valor, String liquido, String referencia) {
        return "{\"object\":\"payment\",\"id\":\"" + id + "\",\"customer\":\"cus_x\",\"billingType\":\"PIX\",\"status\":\""
                + status + "\",\"value\":" + valor + (liquido == null ? "" : ",\"netValue\":" + liquido)
                + ",\"dueDate\":\"2026-12-20\",\"externalReference\":\"" + referencia
                + "\",\"clientPaymentDate\":\"2026-12-05\",\"paymentDate\":\"2026-12-05\"}";
    }

    // ───────────── saldo do Asaas ─────────────

    @Test
    void saldo_VemDoAsaas_EFicaGuardado60sPorClinica() throws Exception {
        aos(Duration.ZERO);
        JsonNode primeiro = saldo(dono);
        assertTrue(primeiro.get("disponivel").asBoolean());
        assertEquals(0, new BigDecimal("1234.56").compareTo(primeiro.get("saldo").decimalValue()));
        assertEquals("2026-12-10T12:00:00", primeiro.get("consultadoEm").asString(), "horário de Brasília, mesmo com a JVM em UTC");
        assertTrue(primeiro.get("motivo").isNull());

        aos(Duration.ofSeconds(59));
        when(asaasClinica.saldo(any())).thenReturn(new BigDecimal("999.00"));
        assertEquals(0, new BigDecimal("1234.56").compareTo(saldo(dono).get("saldo").decimalValue()), "dentro dos 60 s");
        verify(asaasClinica, times(1)).saldo(any());

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(20));
        conectar(outra);
        assertEquals(0, new BigDecimal("999.00").compareTo(saldo(usuario(outra, RoleEnum.PROPRIETARIO)).get("saldo").decimalValue()),
                "cada clínica tem o seu");

        aos(Duration.ofSeconds(61));
        assertEquals(0, new BigDecimal("999.00").compareTo(saldo(dono).get("saldo").decimalValue()), "venceu: consulta de novo");
        verify(asaasClinica, times(3)).saldo(any());
    }

    @Test
    void webhookQueMexeEmDinheiro_DescartaOSaldoGuardado_OsOutrosNao() throws Exception {
        aos(Duration.ZERO);
        saldo(dono);
        // Cobrança criada no painel do Asaas (o Bokka não conhece): o saldo mudou do mesmo jeito
        webhook(clinica, "evt_criada", "PAYMENT_CREATED", pagamento("pay_painel", "PENDING", "50.00", null, "x"));
        webhook(clinica, "evt_vencida", "PAYMENT_OVERDUE", pagamento("pay_painel", "OVERDUE", "50.00", null, "x"));
        saldo(dono);
        verify(asaasClinica, times(1)).saldo(any());

        webhook(clinica, "evt_paga", "PAYMENT_RECEIVED", pagamento("pay_painel", "RECEIVED", "50.00", "48.01", "x"));
        saldo(dono);
        verify(asaasClinica, times(2)).saldo(any());

        webhook(clinica, "evt_estorno", "PAYMENT_REFUNDED", pagamento("pay_painel", "REFUNDED", "50.00", "48.01", "x"));
        saldo(dono);
        verify(asaasClinica, times(3)).saldo(any());
    }

    @Test
    void webhookDuranteAConsulta_OSaldoVelhoNaoFicaGuardado() throws Exception {
        aos(Duration.ZERO);
        when(asaasClinica.saldo(any())).thenAnswer(i -> {
            // O pagamento chega enquanto o Asaas ainda responde com o saldo de antes dele
            saldoService.invalidar(clinica.getId());
            return new BigDecimal("100.00");
        }).thenReturn(new BigDecimal("150.00"));

        assertEquals(0, new BigDecimal("100.00").compareTo(saldo(dono).get("saldo").decimalValue()));
        assertEquals(0, new BigDecimal("150.00").compareTo(saldo(dono).get("saldo").decimalValue()), "consulta de novo");
        verify(asaasClinica, times(2)).saldo(any());
    }

    @Test
    void asaasFora_DevolveIndisponivel_SemErro_ETentaDeNovoEm15s() throws Exception {
        aos(Duration.ZERO);
        when(asaasClinica.saldo(any())).thenThrow(new AsaasClinicaApiException(503, "")).thenReturn(new BigDecimal("10.00"));

        JsonNode r = saldo(dono);
        assertFalse(r.get("disponivel").asBoolean());
        assertEquals("ASAAS_INDISPONIVEL", r.get("motivo").asString());
        assertTrue(r.get("saldo").isNull());

        aos(Duration.ofSeconds(14));
        assertFalse(saldo(dono).get("disponivel").asBoolean(), "a falha fica guardada por pouco tempo");
        verify(asaasClinica, times(1)).saldo(any());

        aos(Duration.ofSeconds(16));
        assertTrue(saldo(dono).get("disponivel").asBoolean());
        verify(asaasClinica, times(2)).saldo(any());
    }

    @Test
    void asaasLento_RespondeIndisponivelNoPrazo() throws Exception {
        when(asaasClinica.saldo(any())).thenAnswer(i -> {
            Thread.sleep(8_000);
            return BigDecimal.ONE;
        });
        long inicio = System.nanoTime();
        JsonNode r = saldo(dono);
        long ms = Duration.ofNanos(System.nanoTime() - inicio).toMillis();

        assertFalse(r.get("disponivel").asBoolean());
        assertEquals("ASAAS_INDISPONIVEL", r.get("motivo").asString());
        assertTrue(ms < 7_000, "não espera o Asaas além do prazo (" + ms + " ms)");
    }

    @Test
    void chaveRecusada_MarcaAConexao_EDepoisNemChamaOAsaas() throws Exception {
        aos(Duration.ZERO);
        when(asaasClinica.saldo(any())).thenThrow(new AsaasClinicaApiException(401, ""));

        assertEquals("CHAVE_RECUSADA", saldo(dono).get("motivo").asString());
        assertEquals(SyncStatusAsaasEnum.ERRO_AUTH, conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getSyncStatus());

        aos(Duration.ofSeconds(20));
        assertEquals("CHAVE_RECUSADA", saldo(dono).get("motivo").asString());
        verify(asaasClinica, times(1)).saldo(any());
    }

    @Test
    void conectarEDesconectar_DescartamOSaldoGuardado() throws Exception {
        aos(Duration.ZERO);
        when(asaasClinica.statusConta(any())).thenReturn(new AsaasClinicaClient.StatusConta("APPROVED", "APPROVED", "APPROVED", "APPROVED"));
        when(asaasClinica.dadosComerciais(any())).thenReturn(new AsaasClinicaClient.DadosComerciais("Sorriso Ltda", "fin@sorriso.com"));
        when(asaasClinica.opcoesMunicipais(any())).thenReturn(new AsaasClinicaClient.OpcoesMunicipais("CERTIFICATE", true));
        when(asaasClinica.criarWebhook(any(), any())).thenReturn("wh_nova");
        assertTrue(saldo(dono).get("disponivel").asBoolean());

        assertEquals(200, chamar(HttpMethod.POST, "/api/financeiro/asaas/desconectar", dono, null).getStatus());
        assertEquals("SEM_CONEXAO", saldo(dono).get("motivo").asString(), "não mostra o saldo de antes por 60 s");

        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/financeiro/asaas/conectar", dono,
                JSON.writeValueAsString(Map.of("apiKey", CHAVE_ASAAS)));
        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertTrue(saldo(dono).get("disponivel").asBoolean(), "não segura o SEM_CONEXAO por 15 s");
        verify(asaasClinica, times(2)).saldo(any());
    }

    @Test
    void semConexao_DevolveSemConexao_SemChamarOAsaas() throws Exception {
        Clinica semAsaas = clinica();
        ativa(semAsaas, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + semAsaas.getId(), HOJE.plusDays(20));

        JsonNode r = saldo(usuario(semAsaas, RoleEnum.PROPRIETARIO));
        assertFalse(r.get("disponivel").asBoolean());
        assertEquals("SEM_CONEXAO", r.get("motivo").asString());
        verify(asaasClinica, never()).saldo(any());
    }

    @Test
    void saldo_SoProprietarioESocio_ForaDoPlanoNoStart() throws Exception {
        assertTrue(saldo(usuario(clinica, RoleEnum.SOCIO)).get("disponivel").asBoolean());

        MockHttpServletResponse financeiro = get(SALDO, usuario(clinica, RoleEnum.FINANCEIRO));
        erro(financeiro, 403, "Somente o proprietário ou sócio pode ver o saldo da conta Asaas do consultório.");
        assertEquals(403, get(SALDO, usuario(clinica, RoleEnum.ADMINISTRADOR)).getStatus());
        assertEquals(403, get(SALDO, null).getStatus(), "sem login");

        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(20));
        MockHttpServletResponse r = get(SALDO, usuario(start, RoleEnum.PROPRIETARIO));
        assertEquals(403, r.getStatus());
        assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
        verify(asaasClinica, times(1)).saldo(any());
    }

    // ───────────── versão do financeiro ─────────────

    @Test
    void versao_SobeACadaMudancaNasContas_ESoDaPropriaClinica() throws Exception {
        assertEquals(0L, versao());
        assertTrue(json(get(VERSAO, dono)).get("atualizadoEm").isNull());

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(20));
        User donoDaOutra = usuario(outra, RoleEnum.PROPRIETARIO);

        long v = versao();
        Map<String, Object> nova = new LinkedHashMap<>();
        nova.put("pacienteId", paciente.getId());
        nova.put("descricao", "Consulta");
        nova.put("valorTotal", 300.0);
        nova.put("formaPagamento", "PIX");
        nova.put("dataVencimento", hoje.plusDays(5).toString());
        nova.put("status", "PENDENTE");
        MockHttpServletResponse criada = chamar(HttpMethod.POST, CONTAS, dono, JSON.writeValueAsString(nova));
        assertEquals(201, criada.getStatus(), criada.getContentAsString());
        assertTrue(versao() > v, "criou conta a receber");
        assertNotNull(json(get(VERSAO, dono)).get("atualizadoEm").asString());

        nova.put("numeroParcelas", 3);
        nova.put("tipoPagamento", "PARCELADO");
        v = versao();
        assertEquals(201, chamar(HttpMethod.POST, CONTAS, dono, JSON.writeValueAsString(nova)).getStatus());
        assertTrue(versao() > v, "criou contas parceladas");

        ContaReceber conta = contaRepository.findById(json(criada).get("id").asString()).orElseThrow();
        v = versao();
        assertEquals(200, receber(conta, 50.0).getStatus());
        assertTrue(versao() > v, "baixa manual");

        v = versao();
        nova.remove("numeroParcelas");
        nova.remove("tipoPagamento");
        nova.put("descricao", "Consulta editada");
        assertEquals(200, chamar(HttpMethod.PUT, CONTAS + "/" + conta.getId(), dono, JSON.writeValueAsString(nova)).getStatus());
        assertTrue(versao() > v, "edição");

        v = versao();
        assertEquals(204, chamar(HttpMethod.DELETE, CONTAS + "/" + conta.getId(), dono, null).getStatus());
        assertTrue(versao() > v, "exclusão");

        Map<String, Object> despesa = new LinkedHashMap<>();
        despesa.put("descricao", "Luvas");
        despesa.put("categoria", "MATERIAL_ODONTOLOGICO");
        despesa.put("valor", 80.0);
        despesa.put("dataVencimento", hoje.plusDays(3).toString());
        despesa.put("status", "PENDENTE");
        v = versao();
        MockHttpServletResponse paga = chamar(HttpMethod.POST, "/api/contas-pagar", dono, JSON.writeValueAsString(despesa));
        assertEquals(201, paga.getStatus(), paga.getContentAsString());
        assertTrue(versao() > v, "criou conta a pagar");
        String despesaId = json(paga).get("id").asString();

        despesa.put("numeroParcelas", 2);
        despesa.put("tipoPagamento", "PARCELADO");
        v = versao();
        assertEquals(201, chamar(HttpMethod.POST, "/api/contas-pagar", dono, JSON.writeValueAsString(despesa)).getStatus());
        assertTrue(versao() > v, "criou contas a pagar parceladas");

        despesa.remove("numeroParcelas");
        despesa.remove("tipoPagamento");
        despesa.put("status", "PAGO");
        v = versao();
        assertEquals(200, chamar(HttpMethod.PUT, "/api/contas-pagar/" + despesaId, dono, JSON.writeValueAsString(despesa)).getStatus());
        assertTrue(versao() > v, "pagou a despesa");

        v = versao();
        assertEquals(204, chamar(HttpMethod.DELETE, "/api/contas-pagar/" + despesaId, dono, null).getStatus());
        assertTrue(versao() > v, "excluiu a despesa");

        Procedimento p = procedimentoRepository.save(Procedimento.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .nomeProcedimento(NomeProcedimentoEnum.RESTAURACAO_RESINA).status(StatusProcedimentoEnum.ORCADO)
                .valor(300.0).tipoPagamento(TipoPagamentoProcedimentoEnum.A_VISTA)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        v = versao();
        assertEquals(201, chamar(HttpMethod.POST, "/api/procedimentos/" + p.getId() + "/contas-receber", dono,
                JSON.writeValueAsString(Map.of("dataPrimeiroVencimento", hoje.plusDays(7).toString()))).getStatus());
        assertTrue(versao() > v, "gerou contas do procedimento");

        assertEquals(0L, json(get(VERSAO, donoDaOutra)).get("versao").asLong(), "a outra clínica não muda");
    }

    @Test
    void versao_SobeNaBaixaENoEstornoDoAsaas_ENaoSobeEmEventoSemEfeitoNaConta() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta);

        long v = versao();
        webhook(clinica, "evt_criada", "PAYMENT_CREATED", pagamento(pay, "PENDING", "100.00", null, conta.getId()));
        assertEquals(v, versao(), "nada mudou nas contas");

        webhook(clinica, "evt_paga", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "98.01", conta.getId()));
        long depoisDaBaixa = versao();
        assertTrue(depoisDaBaixa > v, "baixa do Asaas");

        webhook(clinica, "evt_estorno", "PAYMENT_REFUNDED", pagamento(pay, "REFUNDED", "100.00", "98.01", conta.getId()));
        assertTrue(versao() > depoisDaBaixa, "estorno do Asaas");
    }

    @Test
    void versao_ExigeOFinanceiro() throws Exception {
        User estoquista = userRepository.save(User.builder().name("Estoque").email(UUID.randomUUID() + "@teste.com")
                .password("x").clinicaId(clinica.getId()).role(RoleEnum.ESTOQUISTA)
                .permissoes(EnumSet.of(PermissaoEnum.ESTOQUE)).ativo(true).build());
        assertEquals(403, get(VERSAO, estoquista).getStatus());
        assertEquals(403, get(VERSAO, null).getStatus(), "sem login");
        assertEquals(200, get(VERSAO, usuario(clinica, RoleEnum.FINANCEIRO)).getStatus());
    }

    // ───────────── valor líquido no recebimento ─────────────

    @Test
    void pagamentoDoAsaas_GuardaTaxaELiquido_ManualFicaComOValorCheio() throws Exception {
        ContaReceber conta = conta(200.0, 0.0);
        assertEquals(200, receber(conta, 100.0).getStatus());
        String pay = gerarPix(conta);

        webhook(clinica, "evt_paga", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "98.01", conta.getId()));

        Recebimento manual = recarregar(conta).getRecebimentos().get(0);
        assertEquals(OrigemRecebimentoEnum.MANUAL, manual.getOrigem());
        assertEquals(100.0, manual.getValorLiquido(), 0.001);
        assertNull(manual.getTaxaAsaas());
        Recebimento asaas = doAsaas(conta);
        assertEquals(100.0, asaas.getValor(), 0.001);
        assertEquals(1.99, asaas.getTaxaAsaas(), 0.001);
        assertEquals(98.01, asaas.getValorLiquido(), 0.001);
    }

    @Test
    void pagoAcimaDoSaldo_ATaxaInteiraSaiDoQueEntrou_ComPisoEmZero() throws Exception {
        ContaReceber parcial = conta(100.0, 0.0);
        String pay = gerarPix(parcial);
        doThrow(new AsaasClinicaApiException(400, "invalid_action")).when(asaasClinica).removerCobranca(any(), eq(pay));
        assertEquals(200, receber(parcial, 40.0).getStatus());
        webhook(clinica, "evt_1", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "98.01", parcial.getId()));

        Recebimento r = doAsaas(parcial);
        assertEquals(60.0, r.getValor(), 0.001);
        assertEquals(1.99, r.getTaxaAsaas(), 0.001);
        assertEquals(58.01, r.getValorLiquido(), 0.001, "98,01 creditado - 40 a devolver");

        ContaReceber quaseQuitada = conta(100.0, 0.0);
        String pay2 = gerarPix(quaseQuitada);
        doThrow(new AsaasClinicaApiException(400, "invalid_action")).when(asaasClinica).removerCobranca(any(), eq(pay2));
        assertEquals(200, receber(quaseQuitada, 99.0).getStatus());
        webhook(clinica, "evt_2", "PAYMENT_RECEIVED", pagamento(pay2, "RECEIVED", "100.00", "98.01", quaseQuitada.getId()));

        Recebimento piso = doAsaas(quaseQuitada);
        assertEquals(1.0, piso.getValor(), 0.001);
        assertEquals(0.0, piso.getValorLiquido(), 0.001, "nunca negativo");
    }

    @Test
    void taxaQueChegaDepois_CompletaORecebimentoEACobranca() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta);

        webhook(clinica, "evt_confirmada", "PAYMENT_CONFIRMED", pagamento(pay, "CONFIRMED", "100.00", null, conta.getId()));
        assertNull(doAsaas(conta).getValorLiquido(), "ainda sem a taxa");
        assertNull(doAsaas(conta).getTaxaAsaas());

        long v = versao();
        webhook(clinica, "evt_recebida", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "97.50", conta.getId()));
        Recebimento r = doAsaas(conta);
        assertEquals(2.50, r.getTaxaAsaas(), 0.001);
        assertEquals(97.50, r.getValorLiquido(), 0.001);
        assertTrue(versao() > v, "a tela recarrega para mostrar o líquido");
        AsaasCobrancaPaciente c = cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow();
        assertEquals(0, new BigDecimal("97.50").compareTo(c.getValorLiquido()));
        assertEquals(0, new BigDecimal("2.50").compareTo(c.getTaxaAsaas()));
        assertEquals(1, recarregar(conta).getRecebimentos().size(), "completa, não cria outro");

        webhook(clinica, "evt_recebida_2", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "90.00", conta.getId()));
        assertEquals(97.50, doAsaas(conta).getValorLiquido(), 0.001, "uma vez preenchida, não muda");
    }

    @Test
    void taxaNumaSegundaConfirmacao_TambemCompletaACobranca() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta);
        webhook(clinica, "evt_c1", "PAYMENT_CONFIRMED", pagamento(pay, "CONFIRMED", "100.00", null, conta.getId()));
        webhook(clinica, "evt_c2", "PAYMENT_CONFIRMED", pagamento(pay, "CONFIRMED", "100.00", "96.00", conta.getId()));

        AsaasCobrancaPaciente c = cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow();
        assertEquals(0, new BigDecimal("96.00").compareTo(c.getValorLiquido()));
        assertEquals(96.0, doAsaas(conta).getValorLiquido(), 0.001);

        webhook(clinica, "evt_c3", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "90.00", conta.getId()));
        c = cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow();
        assertEquals(0, new BigDecimal("96.00").compareTo(c.getValorLiquido()), "a cobrança e o recebimento ficam iguais");
        assertEquals(0, new BigDecimal("4.00").compareTo(c.getTaxaAsaas()));
        assertEquals(96.0, doAsaas(conta).getValorLiquido(), 0.001);
    }

    @Test
    void reentregaDeUmPagamentoJaSomado_CompletaATaxaSemSomarDeNovo() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta);
        webhook(clinica, "evt_r1", "PAYMENT_CONFIRMED", pagamento(pay, "CONFIRMED", "100.00", null, conta.getId()));
        // Gravação da cobrança caída depois da baixa: a nova entrega passa pela baixa outra vez
        mongoTemplate.updateFirst(org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("asaasPaymentId").is(pay)),
                new org.springframework.data.mongodb.core.query.Update().set("status", "PENDENTE").set("aberta", true)
                        .unset("valorBaixado"), AsaasCobrancaPaciente.class);

        webhook(clinica, "evt_r2", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "98.01", conta.getId()));

        ContaReceber depois = recarregar(conta);
        assertEquals(100.0, depois.getValorPago(), 0.001);
        assertEquals(1, depois.getRecebimentos().size());
        assertEquals(98.01, doAsaas(conta).getValorLiquido(), 0.001);
    }

    @Test
    void liquidoSemSentido_NaoViraTaxa() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta);
        webhook(clinica, "evt_paga", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "120.00", conta.getId()));

        assertNull(doAsaas(conta).getTaxaAsaas());
        assertNull(doAsaas(conta).getValorLiquido());
        assertEquals(StatusFinanceiroEnum.PAGO, recarregar(conta).getStatus(), "a baixa vale do mesmo jeito");
        AsaasCobrancaPaciente c = cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow();
        assertNull(c.getValorLiquido(), "a cobrança também não grava líquido sem sentido");
        assertNull(c.getTaxaAsaas());

        webhook(clinica, "evt_negativo", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "-5.00", conta.getId()));
        assertNull(cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow().getTaxaAsaas());

        webhook(clinica, "evt_valido", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "98.01", conta.getId()));
        c = cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow();
        assertEquals(0, new BigDecimal("1.99").compareTo(c.getTaxaAsaas()), "o líquido inválido não trava o válido depois");
        assertEquals(98.01, doAsaas(conta).getValorLiquido(), 0.001);
    }

    @Test
    void liquidoEstimadoDaCobrancaEmAberto_NaoImpedeATaxaDoPagamento() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        String pay = gerarPix(conta);
        webhook(clinica, "evt_upd_ruim", "PAYMENT_UPDATED", pagamento(pay, "PENDING", "100.00", "130.00", conta.getId()));
        assertNull(cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow().getValorLiquido(),
                "líquido sem sentido não entra nem na cobrança em aberto");
        webhook(clinica, "evt_upd", "PAYMENT_UPDATED", pagamento(pay, "PENDING", "100.00", "99.01", conta.getId()));
        webhook(clinica, "evt_conf", "PAYMENT_CONFIRMED", pagamento(pay, "CONFIRMED", "100.00", null, conta.getId()));
        webhook(clinica, "evt_rec", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "98.01", conta.getId()));

        AsaasCobrancaPaciente c = cobrancaPacienteRepository.findByClinicaIdAndAsaasPaymentId(clinica.getId(), pay).orElseThrow();
        assertEquals(0, new BigDecimal("98.01").compareTo(c.getValorLiquido()));
        assertEquals(0, new BigDecimal("1.99").compareTo(c.getTaxaAsaas()));
        assertEquals(98.01, doAsaas(conta).getValorLiquido(), 0.001);
    }

    @Test
    void listagemDasContas_TrazOHistoricoComOLiquido_ParaATelaSomarPorRecebimento() throws Exception {
        ContaReceber conta = conta(100.0, 0.0);
        assertEquals(200, receber(conta, 30.0).getStatus());
        Map<String, Object> marcarPaga = new LinkedHashMap<>();
        marcarPaga.put("pacienteId", paciente.getId());
        marcarPaga.put("descricao", "Restauração");
        marcarPaga.put("valorTotal", 100.0);
        marcarPaga.put("formaPagamento", "PIX");
        marcarPaga.put("dataVencimento", hoje.plusDays(10).toString());
        marcarPaga.put("status", "PAGO");
        assertEquals(200, chamar(HttpMethod.PUT, CONTAS + "/" + conta.getId(), dono, JSON.writeValueAsString(marcarPaga)).getStatus());

        JsonNode lista = json(get(CONTAS, dono));
        JsonNode daConta = null;
        for (JsonNode c : lista) {
            if (conta.getId().equals(c.get("id").asString())) daConta = c;
        }
        assertNotNull(daConta);
        JsonNode recs = daConta.get("recebimentos");
        assertEquals(2, recs.size());
        assertEquals(30.0, recs.get(0).get("valorLiquido").asDouble(), 0.001);
        assertEquals(hoje.toString(), recs.get(0).get("data").asString());
        assertEquals("EDICAO", recs.get(1).get("origem").asString());
        assertEquals(70.0, recs.get(1).get("valorLiquido").asDouble(), 0.001);
        assertTrue(recs.get(1).get("taxaAsaas").isNull());
    }
}
