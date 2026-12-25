package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaApiException;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovaCobranca;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovoCliente;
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
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.AsaasFinanceiroConexao;
import com.example.demo.model.AsaasFinanceiroWebhookEvento;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Endereco;
import com.example.demo.model.Paciente;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaPacienteRepository;
import com.example.demo.repository.AsaasFinanceiroConexaoRepository;
import com.example.demo.repository.AsaasFinanceiroWebhookEventoRepository;
import com.example.demo.repository.AsaasPacienteVinculoRepository;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.util.FusoBrasil;
import org.bson.Document;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Cobrança de paciente pela conta Asaas da clínica (Pix e boleto) e processamento do webhook com baixa na conta a
 * receber. A cobrança é uma opção a mais: a conta a receber de quem não usa o Asaas não muda.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_cobranca",
        "asaas-financeiro.encryption-key=" + AsaasFinanceiroIntegracaoTest.CHAVE_AES,
        "asaas-financeiro.webhook-base-url=https://api.bokka.test",
        "asaas-financeiro.ambiente=PRODUCAO",
        "asaas-financeiro.consulta-timeout-ms=2000"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class AsaasCobrancaIntegracaoTest extends AssinaturaTestBase {

    private static final String CHAVE_ASAAS = AsaasFinanceiroIntegracaoTest.CHAVE_ASAAS;
    private static final String TOKEN_CLINICA = "f".repeat(64);
    private static final String COBRANCAS = "/api/financeiro/asaas/cobrancas";
    private static final String CPF_PACIENTE = "529.982.247-25";
    private static final String CPF_RESPONSAVEL = "111.444.777-35";

    @MockitoBean AsaasClinicaClient asaasClinica;
    @Autowired AsaasFinanceiroConexaoRepository conexaoRepository;
    @MockitoSpyBean AsaasCobrancaPacienteRepository cobrancaPacienteRepository;
    @Autowired AsaasPacienteVinculoRepository vinculoRepository;
    @Autowired AsaasFinanceiroWebhookEventoRepository eventoFinanceiroRepository;
    @Autowired ContaReceberRepository contaRepository;
    @Autowired PacienteRepository pacienteRepository;
    @Autowired CriptografiaAsaasFinanceiro cripto;
    @Autowired AsaasFinanceiroIndices indices;

    private Clinica clinica;
    private User dono;
    private Paciente paciente;
    private LocalDate hoje;
    private int pagamentos;

    @BeforeEach
    void preparar() {
        indices.criar();
        reset(asaasClinica);
        hoje = FusoBrasil.hoje();
        when(asaasClinica.buscarClientePorCpfCnpj(any(), anyString())).thenReturn(null);
        when(asaasClinica.criarCliente(any(), any())).thenAnswer(i -> "cus_" + UUID.randomUUID());
        when(asaasClinica.criarCobranca(any(), any())).thenAnswer(i -> {
            NovaCobranca n = i.getArgument(1);
            String id = "pay_" + (++pagamentos) + "_" + UUID.randomUUID().toString().substring(0, 8);
            return new AsaasClinicaClient.Cobranca(id, "PENDING", n.billingType(), n.valor(), null, n.vencimento(),
                    "https://www.asaas.com/i/" + id, "https://www.asaas.com/b/pdf/" + id, n.externalReference(), false, null, null, null);
        });
        when(asaasClinica.pixQrCode(any(), anyString())).thenReturn(
                new AsaasClinicaClient.PixQrCode("iVBORw0KGgo=", "00020101021226820014br.gov.bcb.pix", null));
        when(asaasClinica.linhaDigitavel(any(), anyString())).thenReturn(
                new AsaasClinicaClient.LinhaDigitavel("23793.38128 60000.000003 00000.000400 1 92040000020000", "23791920400000200003381260000000000000000040"));
        when(asaasClinica.buscarCobrancasPorReferencia(any(), anyString())).thenReturn(List.of());

        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), HOJE.plusDays(20));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        conectar(clinica);
        paciente = paciente(clinica, b -> {});
    }

    /** A correção de um orçamento pode remover a conta entre a leitura e a reserva: ela é lida de novo. */
    @Test
    void contaRemovidaDepoisDaReserva_NaoECobrada() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        org.mockito.Mockito.doAnswer(chamada -> {
            Object reserva = mongoTemplate.save(chamada.<AsaasCobrancaPaciente>getArgument(0));
            contaRepository.deleteById(conta.getId());
            return reserva;
        }).when(cobrancaPacienteRepository).save(any(AsaasCobrancaPaciente.class));

        MockHttpServletResponse r = gerar(dono, conta.getId(), "PIX");

        assertEquals(404, r.getStatus(), r.getContentAsString());
        verify(asaasClinica, never()).criarCobranca(any(), any());
        assertTrue(cobrancasDaClinica().isEmpty(), "a reserva é liberada");
    }

    // ───────────── apoio ─────────────

    private void conectar(Clinica c) {
        conexaoRepository.save(AsaasFinanceiroConexao.builder().clinicaId(c.getId()).ambiente(AmbienteAsaasEnum.PRODUCAO)
                .apiKeyEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_API_KEY, CHAVE_ASAAS))
                .apiKeyUltimos4(CHAVE_ASAAS.substring(CHAVE_ASAAS.length() - 4)).webhookIdAsaas("wh_" + c.getId())
                .webhookTokenEncrypted(cripto.cifrar(c.getId(), CriptografiaAsaasFinanceiro.CAMPO_WEBHOOK_TOKEN, TOKEN_CLINICA))
                .syncStatus(SyncStatusAsaasEnum.ATIVO).conectadoEm(LocalDateTime.now().withNano(0)).build());
    }

    private Paciente paciente(Clinica c, java.util.function.Consumer<Paciente.PacienteBuilder> ajuste) {
        Paciente.PacienteBuilder b = Paciente.builder().clinicaId(c.getId()).nomeCompleto("Maria Souza").cpf(CPF_PACIENTE)
                .email("maria@exemplo.com").telefoneCelular("(11) 98765-4321").ativo(true)
                .createdAt(LocalDateTime.now().minusDays(30)).updatedAt(LocalDateTime.now().minusDays(30));
        ajuste.accept(b);
        return pacienteRepository.save(b.build());
    }

    private ContaReceber conta(Paciente p, double total, double pago) {
        return contaRepository.save(ContaReceber.builder().clinicaId(p.getClinicaId()).pacienteId(p.getId())
                .descricao("Canal no dente 36 com pulpite irreversível").valorTotal(total).valorPago(pago)
                .formaPagamento(FormaPagamentoEnum.PIX).dataVencimento(hoje.plusDays(10))
                .status(StatusFinanceiroEnum.PENDENTE).createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private MockHttpServletResponse gerar(User ator, String contaId, String tipo) throws Exception {
        return chamar(HttpMethod.POST, COBRANCAS, ator, JSON.writeValueAsString(Map.of("contaReceberId", contaId, "tipo", tipo)));
    }

    private Acesso acessoDaClinica() {
        return new Acesso(AmbienteAsaasEnum.PRODUCAO, CHAVE_ASAAS);
    }

    private AsaasCobrancaPaciente cobrancaDaConta(ContaReceber conta) {
        return cobrancaPacienteRepository.findAll().stream()
                .filter(c -> c.getContaReceberId().equals(conta.getId())).findFirst().orElseThrow();
    }

    private List<AsaasCobrancaPaciente> cobrancasDaClinica() {
        return cobrancaPacienteRepository.findAll().stream().filter(c -> c.getClinicaId().equals(clinica.getId())).toList();
    }

    private ContaReceber recarregar(ContaReceber conta) {
        return contaRepository.findById(conta.getId()).orElseThrow();
    }

    private Document documentoDaConta(ContaReceber conta) {
        return mongoTemplate.findById(new org.bson.types.ObjectId(conta.getId()), Document.class, "contas_receber");
    }

    private MockHttpServletResponse evento(Clinica c, String token, String corpo) throws Exception {
        MockHttpServletResponse r = mvc.perform(request(HttpMethod.POST, "/api/public/webhooks/asaas-financeiro/" + c.getId())
                .contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", token).content(corpo)
                .with(req -> {
                    req.setRemoteAddr("10.77." + (c.getId().hashCode() & 0xff) + ".1");
                    return req;
                })).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private MockHttpServletResponse receber(String eventId, String tipo, String pagamento) throws Exception {
        return evento(clinica, TOKEN_CLINICA, AssinaturaTestBase.evento(eventId, tipo, pagamento));
    }

    private static String pagamento(String id, String status, String valor, String liquido, String referencia, String pagoEm) {
        return "{\"object\":\"payment\",\"id\":\"" + id + "\",\"customer\":\"cus_x\",\"billingType\":\"PIX\",\"status\":\"" + status
                + "\",\"value\":" + valor + (liquido == null ? "" : ",\"netValue\":" + liquido)
                + ",\"dueDate\":\"2026-12-20\"" + (referencia == null ? "" : ",\"externalReference\":\"" + referencia + "\"")
                + (pagoEm == null ? "" : ",\"clientPaymentDate\":\"" + pagoEm + "\",\"paymentDate\":\"" + pagoEm + "\"") + "}";
    }

    private String resultadoDoEvento(String eventId) {
        return eventoFinanceiroRepository.findByClinicaIdAndEventId(clinica.getId(), eventId).orElseThrow().getResultado();
    }

    // ───────────── gerar cobrança ─────────────

    private static final Endereco ENDERECO = Endereco.builder().cep("01310-100").logradouro("Avenida Paulista")
            .numero("1000").complemento("Sala 5").bairro("Bela Vista").cidade("São Paulo").estado("SP").build();

    /** A NFS-e precisa do endereço do tomador: o cliente criado pelo Bokka já leva o do paciente, sem ir para o log. */
    @Test
    void clienteNovoLevaOEnderecoDoPaciente_SemEnderecoNoLog(CapturedOutput saida) throws Exception {
        Paciente comEndereco = paciente(clinica, b -> b.endereco(ENDERECO));
        int inicio = saida.getAll().length();

        assertEquals(200, gerar(dono, conta(comEndereco, 300.0, 0).getId(), "PIX").getStatus());

        ArgumentCaptor<NovoCliente> cliente = ArgumentCaptor.forClass(NovoCliente.class);
        verify(asaasClinica).criarCliente(eq(acessoDaClinica()), cliente.capture());
        assertEquals(new AsaasClinicaClient.EnderecoCliente("01310-100", "Avenida Paulista", "1000", "Sala 5", "Bela Vista"),
                cliente.getValue().endereco());
        assertFalse(cliente.getValue().toString().contains("Paulista"));
        String log = saida.getAll().substring(inicio);
        assertFalse(log.contains("Paulista") || log.contains("01310") || log.contains("Bela Vista") || log.contains("52998224725"), log);
    }

    @Test
    void pacienteSemEndereco_ClienteSemEndereco() throws Exception {
        assertEquals(200, gerar(dono, conta(paciente, 300.0, 0).getId(), "PIX").getStatus());

        ArgumentCaptor<NovoCliente> cliente = ArgumentCaptor.forClass(NovoCliente.class);
        verify(asaasClinica).criarCliente(any(), cliente.capture());
        assertNull(cliente.getValue().endereco());
    }

    /** Um CEP que o Asaas não reconhece não pode impedir a cobrança: cria o cliente de novo sem o endereço. */
    @Test
    void enderecoRecusadoPeloAsaas_CriaOClienteSemEnderecoECobraMesmoAssim(CapturedOutput saida) throws Exception {
        Paciente comEndereco = paciente(clinica, b -> b.endereco(ENDERECO));
        when(asaasClinica.criarCliente(any(), any()))
                .thenThrow(new AsaasClinicaApiException(400, "invalid_postalCode", List.of("O CEP 01310-100 é inválido.")))
                .thenReturn("cus_sem_endereco");
        int inicio = saida.getAll().length();

        MockHttpServletResponse r = gerar(dono, conta(comEndereco, 300.0, 0).getId(), "PIX");

        assertEquals(200, r.getStatus(), r.getContentAsString());
        ArgumentCaptor<NovoCliente> clientes = ArgumentCaptor.forClass(NovoCliente.class);
        verify(asaasClinica, times(2)).criarCliente(any(), clientes.capture());
        assertNotNull(clientes.getAllValues().get(0).endereco());
        assertNull(clientes.getAllValues().get(1).endereco());
        assertEquals("52998224725", clientes.getAllValues().get(1).cpfCnpj());
        String log = saida.getAll().substring(inicio);
        assertFalse(log.contains("01310") || log.contains("Paulista") || log.contains("52998224725"), log);
    }

    @Test
    void asaasForaAoCriarClienteComEndereco_NaoTentaDeNovo() throws Exception {
        Paciente comEndereco = paciente(clinica, b -> b.endereco(ENDERECO));
        when(asaasClinica.criarCliente(any(), any())).thenThrow(new AsaasClinicaApiException(503, ""));

        assertEquals(503, gerar(dono, conta(comEndereco, 300.0, 0).getId(), "PIX").getStatus());
        verify(asaasClinica, times(1)).criarCliente(any(), any());
    }

    @Test
    void gerarPix_CriaClienteECobrancaPeloSaldo_ComDescricaoGenerica_SemMexerNaConta(CapturedOutput saida) throws Exception {
        ContaReceber conta = conta(paciente, 300.0, 100.0);
        Document antes = documentoDaConta(conta);
        int inicio = saida.getAll().length();

        MockHttpServletResponse r = gerar(dono, conta.getId(), "PIX");

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode j = json(r);
        assertEquals("PIX", j.get("tipo").asString());
        assertEquals("PENDENTE", j.get("status").asString());
        assertEquals(0, new BigDecimal("200.00").compareTo(j.get("valor").decimalValue()));
        assertEquals(conta.getDataVencimento().toString(), j.get("vencimento").asString());
        assertEquals("00020101021226820014br.gov.bcb.pix", j.get("pix").get("copiaECola").asString());
        assertTrue(j.get("boleto").isNull());
        assertTrue(j.get("linkPagamento").asString().startsWith("https://www.asaas.com/i/"));

        ArgumentCaptor<NovoCliente> cliente = ArgumentCaptor.forClass(NovoCliente.class);
        verify(asaasClinica).criarCliente(eq(acessoDaClinica()), cliente.capture());
        assertEquals("Maria Souza", cliente.getValue().nome());
        assertEquals("52998224725", cliente.getValue().cpfCnpj());
        assertEquals("11987654321", cliente.getValue().celular());
        ArgumentCaptor<NovaCobranca> cobranca = ArgumentCaptor.forClass(NovaCobranca.class);
        verify(asaasClinica).criarCobranca(eq(acessoDaClinica()), cobranca.capture());
        assertEquals("Atendimento odontológico", cobranca.getValue().descricao(), "nunca o texto clínico da conta");
        assertEquals(conta.getId(), cobranca.getValue().externalReference());
        assertEquals("PIX", cobranca.getValue().billingType());

        assertEquals(antes, documentoDaConta(conta), "gerar a cobrança não altera a conta a receber");
        AsaasCobrancaPaciente salva = cobrancaDaConta(conta);
        assertEquals(StatusCobrancaAsaasEnum.PENDENTE, salva.getStatus());
        assertTrue(salva.getAberta());
        assertEquals(dono.getId(), salva.getCriadaPorUserId());

        String log = saida.getAll().substring(inicio);
        assertFalse(log.contains(CHAVE_ASAAS) || log.contains("52998224725") || log.contains("529.982.247-25")
                || log.contains("dente 36"), "nada de chave, CPF ou dado clínico no log");
        verifyNoInteractions(asaas);
    }

    @Test
    void boleto_DevolveLinhaDigitavel_EParcelaVaiNaDescricaoGenerica() throws Exception {
        ContaReceber conta = conta(paciente, 150.0, 0.0);
        conta.setParcelaAtual(2);
        conta.setNumeroParcelas(3);
        contaRepository.save(conta);

        JsonNode j = json(gerar(dono, conta.getId(), "BOLETO"));

        assertEquals("BOLETO", j.get("tipo").asString());
        assertTrue(j.get("boleto").get("linhaDigitavel").asString().startsWith("23793"));
        assertTrue(j.get("pix").isNull());
        ArgumentCaptor<NovaCobranca> cobranca = ArgumentCaptor.forClass(NovaCobranca.class);
        verify(asaasClinica).criarCobranca(any(), cobranca.capture());
        assertEquals("Atendimento odontológico, parcela 2 de 3", cobranca.getValue().descricao());
    }

    @Test
    void cliqueDuplo_DevolveAMesma_EOutroTipoDa409() throws Exception {
        ContaReceber conta = conta(paciente, 200.0, 0.0);
        String id = json(gerar(dono, conta.getId(), "PIX")).get("id").asString();

        assertEquals(id, json(gerar(dono, conta.getId(), "PIX")).get("id").asString());
        MockHttpServletResponse outro = gerar(dono, conta.getId(), "BOLETO");
        assertEquals(409, outro.getStatus());
        assertTrue(json(outro).get("mensagem").asString().startsWith("Esta conta já tem uma cobrança Pix em aberto"));
        verify(asaasClinica, times(1)).criarCobranca(any(), any());
        assertEquals(1, cobrancasDaClinica().size());
    }

    @Test
    void outraRequisicaoGerandoAgora_409SemChamarOAsaas_EReservaAbandonadaERetomada() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        AsaasCobrancaPaciente reserva = cobrancaPacienteRepository.save(AsaasCobrancaPaciente.builder().clinicaId(clinica.getId())
                .contaReceberId(conta.getId()).pacienteId(paciente.getId()).tipo(com.example.demo.enums.TipoCobrancaAsaasEnum.PIX)
                .status(StatusCobrancaAsaasEnum.CRIANDO).aberta(true)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());

        erro(gerar(dono, conta.getId(), "PIX"), 409,
                "Já existe uma cobrança em processamento para esta conta. Aguarde alguns segundos e verifique novamente.");
        verify(asaasClinica, never()).criarCobranca(any(), any());

        reserva = cobrancaPacienteRepository.findById(reserva.getId()).orElseThrow();
        reserva.setUpdatedAt(LocalDateTime.now().minusMinutes(5));
        cobrancaPacienteRepository.save(reserva);
        assertEquals(200, gerar(dono, conta.getId(), "PIX").getStatus(), "a requisição que reservou caiu: retoma");
        verify(asaasClinica).buscarCobrancasPorReferencia(any(), eq(conta.getId()));
        assertEquals(1, cobrancasDaClinica().size());
    }

    @Test
    void reaproveitaClienteQueAClinicaJaTinhaNoAsaas_SemSobrescrever_EReusaOVinculo() throws Exception {
        when(asaasClinica.buscarClientePorCpfCnpj(any(), eq("52998224725"))).thenReturn("cus_da_clinica");
        ContaReceber primeira = conta(paciente, 100.0, 0.0);
        ContaReceber segunda = conta(paciente, 80.0, 0.0);

        assertEquals(200, gerar(dono, primeira.getId(), "PIX").getStatus());
        paciente.setEmail("novo@exemplo.com");
        paciente.setUpdatedAt(LocalDateTime.now());
        pacienteRepository.save(paciente);
        assertEquals(200, gerar(dono, segunda.getId(), "PIX").getStatus());

        verify(asaasClinica, never()).criarCliente(any(), any());
        verify(asaasClinica, never()).atualizarCliente(any(), anyString(), any());
        verify(asaasClinica, times(1)).buscarClientePorCpfCnpj(any(), anyString());
        ArgumentCaptor<NovaCobranca> cobrancas = ArgumentCaptor.forClass(NovaCobranca.class);
        verify(asaasClinica, times(2)).criarCobranca(any(), cobrancas.capture());
        assertTrue(cobrancas.getAllValues().stream().allMatch(c -> c.customer().equals("cus_da_clinica")));
    }

    @Test
    void clienteCriadoPeloBokka_EAtualizadoQuandoOCadastroMuda() throws Exception {
        ContaReceber primeira = conta(paciente, 100.0, 0.0);
        ContaReceber segunda = conta(paciente, 80.0, 0.0);
        assertEquals(200, gerar(dono, primeira.getId(), "PIX").getStatus());
        String customer = vinculoRepository.findByClinicaIdAndPacienteId(clinica.getId(), paciente.getId()).orElseThrow().getAsaasCustomerId();

        paciente.setEmail("novo@exemplo.com");
        paciente.setUpdatedAt(LocalDateTime.now().plusSeconds(5));
        pacienteRepository.save(paciente);
        assertEquals(200, gerar(dono, segunda.getId(), "PIX").getStatus());

        ArgumentCaptor<NovoCliente> atualizado = ArgumentCaptor.forClass(NovoCliente.class);
        verify(asaasClinica).atualizarCliente(any(), eq(customer), atualizado.capture());
        assertEquals("novo@exemplo.com", atualizado.getValue().email());
        verify(asaasClinica, times(1)).criarCliente(any(), any());
    }

    @Test
    void vinculoValeSoParaAMesmaConexaoEOMesmoPagador() throws Exception {
        assertEquals(200, gerar(dono, conta(paciente, 100.0, 0.0).getId(), "PIX").getStatus());
        assertEquals(200, gerar(dono, conta(paciente, 100.0, 0.0).getId(), "PIX").getStatus());
        verify(asaasClinica, times(1)).criarCliente(any(), any());

        AsaasFinanceiroConexao c = conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow();
        c.setConectadoEm(c.getConectadoEm().plusHours(1));
        conexaoRepository.save(c);
        assertEquals(200, gerar(dono, conta(paciente, 100.0, 0.0).getId(), "PIX").getStatus());
        verify(asaasClinica, times(2)).criarCliente(any(), any());

        paciente.setResponsavelNome("Ana Souza");
        paciente.setResponsavelCpf(CPF_RESPONSAVEL);
        pacienteRepository.save(paciente);
        assertEquals(200, gerar(dono, conta(paciente, 100.0, 0.0).getId(), "PIX").getStatus());
        ArgumentCaptor<NovoCliente> clientes = ArgumentCaptor.forClass(NovoCliente.class);
        verify(asaasClinica, times(3)).criarCliente(any(), clientes.capture());
        assertEquals("11144477735", clientes.getValue().cpfCnpj(), "pagador mudou: cliente do responsável");
    }

    @Test
    void responsavelComCpfEOPagador_ECpfInvalidoDoResponsavelBarraSemChamarOAsaas() throws Exception {
        Paciente crianca = paciente(clinica, b -> b.nomeCompleto("Joãozinho Souza").responsavelNome("Ana Souza")
                .responsavelCpf(CPF_RESPONSAVEL));
        assertEquals(200, gerar(dono, conta(crianca, 90.0, 0.0).getId(), "PIX").getStatus());
        ArgumentCaptor<NovoCliente> cliente = ArgumentCaptor.forClass(NovoCliente.class);
        verify(asaasClinica).criarCliente(any(), cliente.capture());
        assertEquals("Ana Souza", cliente.getValue().nome());
        assertEquals("11144477735", cliente.getValue().cpfCnpj());

        reset(asaasClinica);
        Paciente invalido = paciente(clinica, b -> b.responsavelNome("Pedro").responsavelCpf("123.456.789-00"));
        erro(gerar(dono, conta(invalido, 90.0, 0.0).getId(), "PIX"), 400,
                "O CPF do responsável pelo paciente está inválido. Corrija o cadastro do paciente para gerar a cobrança.");
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void pacienteSemCpfOuComCpfInvalido_400SemChamarOAsaas() throws Exception {
        reset(asaasClinica);
        for (String cpf : new String[]{"", "111.111.111-11", "529.982.247-24"}) {
            Paciente p = paciente(clinica, b -> b.cpf(cpf));
            erro(gerar(dono, conta(p, 90.0, 0.0).getId(), "PIX"), 400,
                    "O CPF do paciente está vazio ou inválido. Corrija o cadastro do paciente para gerar a cobrança.");
        }
        verifyNoInteractions(asaasClinica);
        assertEquals(0, cobrancasDaClinica().size());
    }

    @Test
    void clinicaSemConexaoOuComChaveRecusada_409SemChamarOAsaas() throws Exception {
        Clinica sem = clinica();
        ativa(sem, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_sem", HOJE.plusDays(20));
        User donoSem = usuario(sem, RoleEnum.PROPRIETARIO);
        erro(gerar(donoSem, conta(paciente(sem, b -> {}), 50.0, 0.0).getId(), "PIX"), 409,
                "Conecte a conta Asaas do consultório antes de gerar cobranças pelo Asaas.");

        AsaasFinanceiroConexao c = conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow();
        c.setSyncStatus(SyncStatusAsaasEnum.ERRO_AUTH);
        conexaoRepository.save(c);
        erro(gerar(dono, conta(paciente, 50.0, 0.0).getId(), "PIX"), 409,
                "O Asaas recusou a chave salva (revogada ou expirada). Desconecte e reconecte utilizando uma nova chave de API.");
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void contaPagaCanceladaSemSaldoOuDeOutraClinica_EVencimentoPassado() throws Exception {
        ContaReceber paga = conta(paciente, 100.0, 100.0);
        paga.setStatus(StatusFinanceiroEnum.PAGO);
        contaRepository.save(paga);
        erro(gerar(dono, paga.getId(), "PIX"), 400, "Esta conta a receber já está paga.");

        ContaReceber cancelada = conta(paciente, 100.0, 0.0);
        cancelada.setStatus(StatusFinanceiroEnum.CANCELADO);
        contaRepository.save(cancelada);
        erro(gerar(dono, cancelada.getId(), "PIX"), 400, "Esta conta a receber está cancelada.");

        erro(gerar(dono, conta(paciente, 100.0, 100.0).getId(), "PIX"), 400, "Esta conta a receber não tem saldo em aberto para cobrar.");

        Clinica outra = clinica();
        erro(gerar(dono, conta(paciente(outra, b -> {}), 100.0, 0.0).getId(), "PIX"), 404, "Conta a receber não encontrada.");

        MockHttpServletResponse passado = chamar(HttpMethod.POST, COBRANCAS, dono, JSON.writeValueAsString(Map.of(
                "contaReceberId", conta(paciente, 100.0, 0.0).getId(), "tipo", "PIX", "vencimento", hoje.minusDays(1).toString())));
        assertEquals(400, passado.getStatus());
        assertEquals("A data de vencimento não pode estar no passado.", json(passado).get("mensagem").get("vencimento").asString());

        assertEquals(400, chamar(HttpMethod.POST, COBRANCAS, dono, "{\"contaReceberId\":\"x\"}").getStatus(), "tipo obrigatório");
        assertEquals(400, chamar(HttpMethod.POST, COBRANCAS, dono, "{\"contaReceberId\":\"x\",\"tipo\":\"CARTAO\"}").getStatus());
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void vencimentoDaContaJaPassado_CobraParaHoje_EOPedidoPodeEscolherOutraData() throws Exception {
        ContaReceber atrasada = conta(paciente, 100.0, 0.0);
        atrasada.setDataVencimento(hoje.minusDays(15));
        contaRepository.save(atrasada);
        assertEquals(hoje.toString(), json(gerar(dono, atrasada.getId(), "PIX")).get("vencimento").asString());

        ContaReceber outra = conta(paciente, 100.0, 0.0);
        LocalDate escolhida = hoje.plusDays(3);
        JsonNode j = json(chamar(HttpMethod.POST, COBRANCAS, dono, JSON.writeValueAsString(Map.of(
                "contaReceberId", outra.getId(), "tipo", "BOLETO", "vencimento", escolhida.toString()))));
        assertEquals(escolhida.toString(), j.get("vencimento").asString());
    }

    @Test
    void asaasForaAoCriarCliente_503ENadaFica() throws Exception {
        when(asaasClinica.criarCliente(any(), any())).thenThrow(new AsaasClinicaApiException(0, ""));
        ContaReceber conta = conta(paciente, 100.0, 0.0);

        erro(gerar(dono, conta.getId(), "PIX"), 503, "O Asaas não respondeu. Tente novamente em alguns minutos.");

        assertEquals(0, cobrancasDaClinica().size());
        verify(asaasClinica, never()).criarCobranca(any(), any());
        verify(asaasClinica, never()).buscarCobrancasPorReferencia(any(), anyString());
    }

    @Test
    void criacaoQueCaiuSemResposta_FicaIncerta_EAProximaTentativaAdotaEmVezDeDuplicar() throws Exception {
        ContaReceber conta = conta(paciente, 120.0, 0.0);
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).criarCobranca(any(), any());

        erro(gerar(dono, conta.getId(), "PIX"), 503, "O Asaas não respondeu. Tente novamente em alguns minutos.");
        assertEquals(StatusCobrancaAsaasEnum.INCERTA, cobrancaDaConta(conta).getStatus());

        when(asaasClinica.buscarCobrancasPorReferencia(any(), eq(conta.getId()))).thenReturn(List.of(new AsaasClinicaClient.Cobranca(
                "pay_orfa", "PENDING", "PIX", new BigDecimal("120.00"), null, conta.getDataVencimento(),
                "https://www.asaas.com/i/pay_orfa", null, conta.getId(), false, null, null, null)));
        JsonNode j = json(gerar(dono, conta.getId(), "PIX"));

        assertEquals("PENDENTE", j.get("status").asString());
        assertEquals("pay_orfa", cobrancaDaConta(conta).getAsaasPaymentId());
        assertEquals(1, cobrancasDaClinica().size());
        verify(asaasClinica, times(1)).criarCobranca(any(), any());
    }

    @Test
    void orfaQueOPacienteJaPagou_EAdotadaComABaixa_EOWebhookDepoisNaoSomaDeNovo() throws Exception {
        ContaReceber conta = conta(paciente, 300.0, 100.0);
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).criarCobranca(any(), any());
        gerar(dono, conta.getId(), "PIX");
        assertEquals(StatusCobrancaAsaasEnum.INCERTA, cobrancaDaConta(conta).getStatus());

        when(asaasClinica.buscarCobrancasPorReferencia(any(), eq(conta.getId()))).thenReturn(List.of(new AsaasClinicaClient.Cobranca(
                "pay_orfa_paga", "RECEIVED", "PIX", new BigDecimal("200.00"), new BigDecimal("198.01"), conta.getDataVencimento(),
                "https://www.asaas.com/i/pay_orfa_paga", null, conta.getId(), false, LocalDate.of(2026, 12, 3), null, null)));
        JsonNode j = json(gerar(dono, conta.getId(), "PIX"));

        assertEquals("RECEBIDA", j.get("status").asString());
        ContaReceber depois = recarregar(conta);
        assertEquals(300.0, depois.getValorPago(), 0.001);
        assertEquals(StatusFinanceiroEnum.PAGO, depois.getStatus());
        assertEquals(LocalDate.of(2026, 12, 3), depois.getDataPagamento());
        assertEquals(0, new BigDecimal("1.99").compareTo(cobrancaDaConta(conta).getTaxaAsaas()));

        receber("evt_orfa_paga", "PAYMENT_RECEIVED", pagamento("pay_orfa_paga", "RECEIVED", "200.00", "198.01", conta.getId(), "2026-12-03"));
        assertEquals(300.0, recarregar(conta).getValorPago(), 0.001, "a baixa não se repete");
    }

    @Test
    void orfaPagaComContaJaQuitadaAMao_WebhookAdotaEMarcaDuplicidadeSemSomar() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).criarCobranca(any(), any());
        gerar(dono, conta.getId(), "PIX");
        ContaReceber quitada = recarregar(conta);
        quitada.setValorPago(100.0);
        quitada.setStatus(StatusFinanceiroEnum.PAGO);
        contaRepository.save(quitada);

        when(asaasClinica.buscarCobrancasPorReferencia(any(), eq(conta.getId()))).thenReturn(List.of(new AsaasClinicaClient.Cobranca(
                "pay_orfa_dup", "CONFIRMED", "PIX", new BigDecimal("100.00"), null, conta.getDataVencimento(),
                null, null, conta.getId(), false, LocalDate.of(2026, 12, 3), null, null)));
        MockHttpServletResponse r = gerar(dono, conta.getId(), "PIX");

        assertEquals(400, r.getStatus(), "conta já paga: não gera cobrança");

        receber("evt_orfa_dup", "PAYMENT_CONFIRMED", pagamento("pay_orfa_dup", "CONFIRMED", "100.00", null, conta.getId(), "2026-12-03"));
        AsaasCobrancaPaciente c = cobrancaDaConta(conta);
        assertEquals("pay_orfa_dup", c.getAsaasPaymentId(), "o webhook adota a reserva incerta");
        assertTrue(Boolean.TRUE.equals(c.getPagamentoEmDuplicidade()));
        assertEquals(100.0, recarregar(conta).getValorPago(), 0.001, "não soma em conta já quitada");
    }

    @Test
    void orfaEstornadaNaoEAdotada_ECriaUmaNova() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).criarCobranca(any(), any());
        gerar(dono, conta.getId(), "PIX");

        org.mockito.Mockito.doReturn(new AsaasClinicaClient.Cobranca("pay_nova", "PENDING", "PIX",
                new BigDecimal("100.00"), null, conta.getDataVencimento(), null, null, conta.getId(), false, null, null, null))
                .when(asaasClinica).criarCobranca(any(), any());
        when(asaasClinica.buscarCobrancasPorReferencia(any(), eq(conta.getId()))).thenReturn(List.of(new AsaasClinicaClient.Cobranca(
                "pay_estornada", "REFUNDED", "PIX", new BigDecimal("100.00"), null, conta.getDataVencimento(), null, null,
                conta.getId(), false, LocalDate.of(2026, 12, 1), null, null)));

        assertEquals("PENDENTE", json(gerar(dono, conta.getId(), "PIX")).get("status").asString());
        assertEquals("pay_nova", cobrancaDaConta(conta).getAsaasPaymentId());
        assertEquals(StatusFinanceiroEnum.PENDENTE, recarregar(conta).getStatus());
    }

    @Test
    void retomadaDeIncertaQueFalhaAntesDeConferirAOrfa_ContinuaIncerta() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).criarCobranca(any(), any());
        gerar(dono, conta.getId(), "PIX");

        doThrow(new AsaasClinicaApiException(400, "invalid_action")).when(asaasClinica).buscarCobrancasPorReferencia(any(), anyString());
        assertEquals(400, gerar(dono, conta.getId(), "PIX").getStatus());
        assertEquals(StatusCobrancaAsaasEnum.INCERTA, cobrancaDaConta(conta).getStatus(), "o rastro da criação incerta não se perde");

        doThrow(new AsaasClinicaApiException(401, "invalid_access_token")).when(asaasClinica).buscarCobrancasPorReferencia(any(), anyString());
        assertEquals(409, gerar(dono, conta.getId(), "PIX").getStatus());
        assertEquals(StatusCobrancaAsaasEnum.INCERTA, cobrancaDaConta(conta).getStatus());
    }

    @Test
    void motivoDoAsaasComCpfNuncaChegaAoCorpoDaResposta() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        doThrow(new AsaasClinicaApiException(400, "invalid_customer", List.of("O CPF 529.982.247-25 está bloqueado.",
                "Documento 52998224725 do cliente.")))
                .when(asaasClinica).criarCobranca(any(), any());

        MockHttpServletResponse r = gerar(dono, conta.getId(), "PIX");

        assertEquals(400, r.getStatus());
        String corpo = r.getContentAsString();
        assertFalse(corpo.contains("529.982.247-25") || corpo.contains("52998224725"), corpo);
        assertEquals("O Asaas recusou a cobrança. O CPF *** está bloqueado. Documento *** do cliente.", json(r).get("mensagem").asString());
    }

    @Test
    void estornoDepoisDeMexidaManualNuncaDeixaValorPagoNegativo() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        gerar(dono, conta.getId(), "PIX");
        String pay = cobrancaDaConta(conta).getAsaasPaymentId();
        receber("evt_p_neg", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", null, conta.getId(), "2026-12-05"));
        ContaReceber mexida = recarregar(conta);
        mexida.setValorPago(20.0);
        contaRepository.save(mexida);

        receber("evt_e_neg", "PAYMENT_REFUNDED", pagamento(pay, "REFUNDED", "100.00", null, conta.getId(), "2026-12-05"));

        ContaReceber depois = recarregar(conta);
        assertEquals(0.0, depois.getValorPago(), 0.001);
        assertEquals(StatusFinanceiroEnum.PENDENTE, depois.getStatus());
    }

    @Test
    void asaasRecusaACobranca_400ComOMotivoDoAsaas_ELiberaParaTentarDeNovo() throws Exception {
        ContaReceber conta = conta(paciente, 3.0, 0.0);
        doThrow(new AsaasClinicaApiException(400, "invalid_value", List.of("O valor mínimo de uma cobrança é R$ 5,00.")))
                .when(asaasClinica).criarCobranca(any(), any());

        erro(gerar(dono, conta.getId(), "PIX"), 400, "O Asaas recusou a cobrança. O valor mínimo de uma cobrança é R$ 5,00.");
        assertEquals(0, cobrancasDaClinica().size());
        assertTrue(vinculoRepository.findByClinicaIdAndPacienteId(clinica.getId(), paciente.getId()).isEmpty(),
                "o cliente é resolvido de novo na próxima tentativa");
    }

    @Test
    void chaveRecusadaAoGerar_409EConexaoViraErroAuth() throws Exception {
        doThrow(new AsaasClinicaApiException(401, "invalid_access_token")).when(asaasClinica).buscarClientePorCpfCnpj(any(), anyString());

        erro(gerar(dono, conta(paciente, 100.0, 0.0).getId(), "PIX"), 409,
                "O Asaas recusou a chave salva (revogada ou expirada). Desconecte e reconecte utilizando uma nova chave de API.");
        assertEquals(SyncStatusAsaasEnum.ERRO_AUTH, conexaoRepository.findByClinicaId(clinica.getId()).orElseThrow().getSyncStatus());
        assertEquals(0, cobrancasDaClinica().size());
    }

    @Test
    void planoStartNaoGeraCobranca() throws Exception {
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_start", HOJE.plusDays(20));
        conectar(start);
        MockHttpServletResponse r = gerar(usuario(start, RoleEnum.PROPRIETARIO), conta(paciente(start, b -> {}), 50.0, 0.0).getId(), "PIX");
        assertEquals(403, r.getStatus());
        assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void consultar_DevolveAMaisRecenteComPix_E404SemCobranca() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        erro(get(COBRANCAS + "/conta/" + conta.getId(), dono), 404, "Esta conta a receber ainda não tem cobrança no Asaas.");
        String id = json(gerar(dono, conta.getId(), "PIX")).get("id").asString();

        JsonNode j = json(get(COBRANCAS + "/conta/" + conta.getId(), dono));
        assertEquals(id, j.get("id").asString());
        assertEquals("00020101021226820014br.gov.bcb.pix", j.get("pix").get("copiaECola").asString());

        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_outra", HOJE.plusDays(20));
        erro(get(COBRANCAS + "/conta/" + conta.getId(), usuario(outra, RoleEnum.PROPRIETARIO)), 404, "Conta a receber não encontrada.");
    }

    @Test
    void contaSemAsaas_FluxoManualContinuaIgual() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        MockHttpServletResponse r = chamar(HttpMethod.PATCH, "/api/contas-receber/" + conta.getId() + "/pagamento?valor=100", dono, null);
        assertEquals(200, r.getStatus(), r.getContentAsString());
        Document doc = documentoDaConta(conta);
        assertEquals("PAGO", doc.getString("status"));
        assertFalse(doc.containsKey("asaasPagamentosBaixados"), "nenhum campo do Asaas em conta que não usa o Asaas");
        verifyNoInteractions(asaasClinica);
    }

    // ───────────── webhook: baixa e idempotência ─────────────

    @Test
    void pagamentoRecebido_DaBaixaNaContaComADataDoPagamento_EReentregaNaoSomaDeNovo() throws Exception {
        ContaReceber conta = conta(paciente, 300.0, 100.0);
        gerar(dono, conta.getId(), "PIX");
        String pay = cobrancaDaConta(conta).getAsaasPaymentId();
        String corpo = pagamento(pay, "RECEIVED", "200.00", "198.01", conta.getId(), "2026-12-05");

        assertEquals(200, receber("evt_1", "PAYMENT_RECEIVED", corpo).getStatus());
        assertEquals(200, receber("evt_1", "PAYMENT_RECEIVED", corpo).getStatus(), "reentrega do mesmo evento");
        assertEquals(200, receber("evt_2", "PAYMENT_RECEIVED", corpo).getStatus(), "outro evento do mesmo pagamento");

        ContaReceber depois = recarregar(conta);
        assertEquals(300.0, depois.getValorPago(), 0.001);
        assertEquals(StatusFinanceiroEnum.PAGO, depois.getStatus());
        assertEquals(LocalDate.of(2026, 12, 5), depois.getDataPagamento());
        AsaasCobrancaPaciente c = cobrancaDaConta(conta);
        assertEquals(StatusCobrancaAsaasEnum.RECEBIDA, c.getStatus());
        assertFalse(c.getAberta());
        assertEquals(0, new BigDecimal("1.99").compareTo(c.getTaxaAsaas()));
        assertEquals(0, new BigDecimal("200.00").compareTo(c.getValorBaixado()));
        assertEquals("PROCESSADO", resultadoDoEvento("evt_1"));
        assertEquals("PROCESSADO", resultadoDoEvento("evt_2"));
        verifyNoInteractions(asaas);
    }

    @Test
    void contaQuitadaAMaoAntesDoPix_NaoSomaEMarcaDuplicidade() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        gerar(dono, conta.getId(), "PIX");
        String pay = cobrancaDaConta(conta).getAsaasPaymentId();
        chamar(HttpMethod.PATCH, "/api/contas-receber/" + conta.getId() + "/pagamento?valor=100", dono, null);

        receber("evt_dup", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "100.00", "99.01", conta.getId(), "2026-12-06"));

        assertEquals(100.0, recarregar(conta).getValorPago(), 0.001);
        assertTrue(cobrancaDaConta(conta).getPagamentoEmDuplicidade());
        assertTrue(json(get(COBRANCAS + "/conta/" + conta.getId(), dono)).get("pagamentoEmDuplicidade").asBoolean());
    }

    @Test
    void estorno_DesfazSoABaixaDestaCobranca_UmaVez_EConfirmacaoDepoisEIgnorada() throws Exception {
        ContaReceber conta = conta(paciente, 300.0, 100.0);
        gerar(dono, conta.getId(), "PIX");
        String pay = cobrancaDaConta(conta).getAsaasPaymentId();
        receber("evt_pago", "PAYMENT_RECEIVED", pagamento(pay, "RECEIVED", "200.00", null, conta.getId(), "2026-12-05"));
        assertEquals(StatusFinanceiroEnum.PAGO, recarregar(conta).getStatus());

        String estorno = pagamento(pay, "REFUNDED", "200.00", null, conta.getId(), "2026-12-05");
        receber("evt_estorno", "PAYMENT_REFUNDED", estorno);
        receber("evt_estorno_2", "PAYMENT_REFUNDED", estorno);
        receber("evt_tarde", "PAYMENT_CONFIRMED", pagamento(pay, "CONFIRMED", "200.00", null, conta.getId(), "2026-12-05"));

        ContaReceber depois = recarregar(conta);
        assertEquals(100.0, depois.getValorPago(), 0.001, "volta ao pagamento manual de antes");
        assertEquals(StatusFinanceiroEnum.PENDENTE, depois.getStatus());
        assertNull(depois.getDataPagamento());
        assertEquals(StatusCobrancaAsaasEnum.ESTORNADA, cobrancaDaConta(conta).getStatus());
        assertEquals("IGNORADO_FORA_DE_ORDEM", resultadoDoEvento("evt_tarde"));
    }

    @Test
    void vencidaDepoisDePagaEIgnorada_ERemovidaLiberaNovaCobranca() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        gerar(dono, conta.getId(), "PIX");
        String pay = cobrancaDaConta(conta).getAsaasPaymentId();

        receber("evt_venc", "PAYMENT_OVERDUE", pagamento(pay, "OVERDUE", "100.00", null, conta.getId(), null));
        assertEquals(StatusCobrancaAsaasEnum.VENCIDA, cobrancaDaConta(conta).getStatus());
        receber("evt_del", "PAYMENT_DELETED", pagamento(pay, "PENDING", "100.00", null, conta.getId(), null));
        assertEquals(StatusCobrancaAsaasEnum.REMOVIDA, cobrancaDaConta(conta).getStatus());

        assertEquals(200, gerar(dono, conta.getId(), "BOLETO").getStatus(), "a removida não ocupa mais a conta");

        ContaReceber outra = conta(paciente, 100.0, 0.0);
        gerar(dono, outra.getId(), "PIX");
        String pay2 = cobrancaDaConta(outra).getAsaasPaymentId();
        receber("evt_p2", "PAYMENT_RECEIVED", pagamento(pay2, "RECEIVED", "100.00", null, outra.getId(), "2026-12-05"));
        receber("evt_v2", "PAYMENT_OVERDUE", pagamento(pay2, "OVERDUE", "100.00", null, outra.getId(), null));
        assertEquals(StatusCobrancaAsaasEnum.RECEBIDA, cobrancaDaConta(outra).getStatus());
        assertEquals("IGNORADO_FORA_DE_ORDEM", resultadoDoEvento("evt_v2"));
    }

    @Test
    void cobrancaCriadaDiretoNoPainel_ERegistradaEIgnorada() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        Document antes = documentoDaConta(conta);
        assertEquals(200, receber("evt_painel", "PAYMENT_RECEIVED",
                pagamento("pay_do_painel", "RECEIVED", "100.00", null, null, "2026-12-05")).getStatus());
        assertEquals("IGNORADO_COBRANCA_DESCONHECIDA", resultadoDoEvento("evt_painel"));
        assertEquals(antes, documentoDaConta(conta));
        assertEquals(0, cobrancasDaClinica().size());
    }

    @Test
    void pagamentoDeCriacaoQueCaiu_OWebhookAdotaAReservaEDaABaixa() throws Exception {
        ContaReceber conta = conta(paciente, 80.0, 0.0);
        doThrow(new AsaasClinicaApiException(0, "")).when(asaasClinica).criarCobranca(any(), any());
        gerar(dono, conta.getId(), "PIX");
        assertEquals(StatusCobrancaAsaasEnum.INCERTA, cobrancaDaConta(conta).getStatus());

        receber("evt_orfa", "PAYMENT_RECEIVED", pagamento("pay_criada_sem_resposta", "RECEIVED", "80.00", null, conta.getId(), "2026-12-07"));

        AsaasCobrancaPaciente c = cobrancaDaConta(conta);
        assertEquals("pay_criada_sem_resposta", c.getAsaasPaymentId());
        assertEquals(StatusCobrancaAsaasEnum.RECEBIDA, c.getStatus());
        assertEquals(StatusFinanceiroEnum.PAGO, recarregar(conta).getStatus());
    }

    @Test
    void eventoDeOutraClinicaNaoMexeNestaCobranca() throws Exception {
        ContaReceber conta = conta(paciente, 100.0, 0.0);
        gerar(dono, conta.getId(), "PIX");
        String pay = cobrancaDaConta(conta).getAsaasPaymentId();

        Clinica b = clinica();
        ativa(b, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_b", HOJE.plusDays(20));
        conectar(b);
        MockHttpServletResponse r = evento(b, TOKEN_CLINICA, AssinaturaTestBase.evento("evt_b", "PAYMENT_RECEIVED",
                pagamento(pay, "RECEIVED", "100.00", null, conta.getId(), "2026-12-05")));

        assertEquals(200, r.getStatus());
        assertEquals(StatusCobrancaAsaasEnum.PENDENTE, cobrancaDaConta(conta).getStatus());
        assertEquals(StatusFinanceiroEnum.PENDENTE, recarregar(conta).getStatus());
        assertEquals("IGNORADO_COBRANCA_DESCONHECIDA",
                eventoFinanceiroRepository.findByClinicaIdAndEventId(b.getId(), "evt_b").orElseThrow().getResultado());
    }

    @Test
    void mesmaEntregaEmAndamento_409ParaOAsaasReenviar_ECorpoInvalido400() throws Exception {
        eventoFinanceiroRepository.save(AsaasFinanceiroWebhookEvento.builder().clinicaId(clinica.getId()).eventId("evt_lento")
                .eventType("PAYMENT_RECEIVED").resultado("PROCESSANDO").recebidoEm(LocalDateTime.now()).build());
        assertEquals(409, receber("evt_lento", "PAYMENT_RECEIVED", pagamento("pay_x", "RECEIVED", "1.00", null, null, null)).getStatus());

        assertEquals(400, evento(clinica, TOKEN_CLINICA, "{\"event\":\"PAYMENT_RECEIVED\"}").getStatus());
        assertEquals(400, evento(clinica, TOKEN_CLINICA, "nao e json").getStatus());
        assertEquals(401, evento(clinica, "token-errado", AssinaturaTestBase.evento("evt_z", "PAYMENT_RECEIVED", "{}")).getStatus());
        assertTrue(eventoFinanceiroRepository.findByClinicaIdAndEventId(clinica.getId(), "evt_z").isEmpty());
    }

    @Test
    void eventoNaoTratadoOuSemPagamento_200Registrado() throws Exception {
        assertEquals(200, evento(clinica, TOKEN_CLINICA, AssinaturaTestBase.evento("evt_conta", "ACCOUNT_STATUS_UPDATED", "null")).getStatus());
        assertEquals("IGNORADO_EVENTO_NAO_TRATADO", resultadoDoEvento("evt_conta"));
        assertTrue(cobrancasDaClinica().isEmpty());
    }
}
