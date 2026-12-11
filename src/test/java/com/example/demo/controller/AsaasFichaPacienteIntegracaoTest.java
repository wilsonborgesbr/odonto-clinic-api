package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient;
import com.example.demo.asaasfinanceiro.AsaasFinanceiroIndices;
import com.example.demo.config.ContaReceberIndices;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusCobrancaAsaasEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoCobrancaAsaasEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.model.AsaasCobrancaPaciente;
import com.example.demo.model.Clinica;
import com.example.demo.model.Dentista;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.User;
import com.example.demo.repository.AsaasCobrancaPacienteRepository;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.repository.ProcedimentoRepository;
import com.example.demo.service.ProcedimentoService;
import com.example.demo.util.FusoBrasil;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Ficha do paciente: gerar as contas a receber de um procedimento que ainda não tem (fluxo manual, independe do Asaas) e
 * listar as contas do paciente com a cobrança Asaas mais recente de cada uma.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_asaas_ficha_paciente",
        "asaas-financeiro.encryption-key=" + AsaasFinanceiroIntegracaoTest.CHAVE_AES,
        "asaas-financeiro.webhook-base-url=https://api.bokka.test",
        "asaas-financeiro.ambiente=PRODUCAO"})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class AsaasFichaPacienteIntegracaoTest extends AssinaturaTestBase {

    private static final String FICHA = "/api/financeiro/asaas/cobrancas/paciente/";

    @MockitoBean AsaasClinicaClient asaasClinica;
    @MockitoSpyBean ProcedimentoRepository procedimentoRepository;
    @MockitoSpyBean ContaReceberRepository contaRepository;
    @Autowired ContaReceberIndices contaReceberIndices;
    @Autowired PacienteRepository pacienteRepository;
    @Autowired AsaasCobrancaPacienteRepository cobrancaPacienteRepository;
    @Autowired AsaasFinanceiroIndices indices;

    private Clinica clinica;
    private User dono;
    private Paciente paciente;
    private LocalDate hoje;

    @BeforeEach
    void preparar() {
        indices.criar();
        contaReceberIndices.criar();
        hoje = FusoBrasil.hoje();
        clinica = clinica();
        ativa(clinica, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + clinica.getId(), HOJE.plusDays(20));
        dono = usuario(clinica, RoleEnum.PROPRIETARIO);
        paciente = paciente(clinica, b -> {});
    }

    // ───────────── apoio ─────────────

    private Paciente paciente(Clinica c, Consumer<Paciente.PacienteBuilder> ajuste) {
        Paciente.PacienteBuilder b = Paciente.builder().clinicaId(c.getId()).nomeCompleto("Maria Souza").cpf("529.982.247-25")
                .tipoPaciente(Paciente.TipoPaciente.PARTICULAR).ativo(true)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now());
        ajuste.accept(b);
        return pacienteRepository.save(b.build());
    }

    /** Com as permissões padrão do cargo (o usuario() da base dá todas). */
    private User comPermissoesDoCargo(Clinica c, RoleEnum role) {
        User u = usuario(c, role);
        u.setPermissoes(EnumSet.copyOf(role.permissoesPadrao()));
        return userRepository.save(u);
    }

    /** Procedimento gravado direto, sem passar pela criação: portanto sem conta a receber. */
    private Procedimento procedimento(Paciente p, Consumer<Procedimento.ProcedimentoBuilder> ajuste) {
        Procedimento.ProcedimentoBuilder b = Procedimento.builder().clinicaId(p.getClinicaId()).pacienteId(p.getId())
                .nomeProcedimento(NomeProcedimentoEnum.RESTAURACAO_RESINA).status(StatusProcedimentoEnum.ORCADO)
                .valor(300.0).tipoPagamento(TipoPagamentoProcedimentoEnum.PARCELADO).numeroParcelas(3)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now());
        ajuste.accept(b);
        return procedimentoRepository.save(b.build());
    }

    private MockHttpServletResponse gerarContas(User ator, String procedimentoId, LocalDate data) throws Exception {
        return chamar(HttpMethod.POST, "/api/procedimentos/" + procedimentoId + "/contas-receber", ator,
                data == null ? null : JSON.writeValueAsString(Map.of("dataPrimeiroVencimento", data.toString())));
    }

    private List<ContaReceber> contasDo(Procedimento p) {
        return contaRepository.findByClinicaIdAndPacienteId(p.getClinicaId(), p.getPacienteId()).stream()
                .filter(c -> p.getId().equals(c.getProcedimentoId()))
                .sorted(Comparator.comparing(ContaReceber::getParcelaAtual)).toList();
    }

    private ContaReceber recarregarConta(ContaReceber c) {
        return contaRepository.findById(c.getId()).orElseThrow();
    }

    private Document documentoDo(Procedimento p) {
        return mongoTemplate.findById(new org.bson.types.ObjectId(p.getId()), Document.class, "procedimentos");
    }

    private ContaReceber conta(Paciente p, String procedimentoId, double total, double pago, LocalDate vencimento, Integer parcela) {
        return contaRepository.save(ContaReceber.builder().clinicaId(p.getClinicaId()).pacienteId(p.getId())
                .procedimentoId(procedimentoId).descricao("Procedimento Restauração em Resina").valorTotal(total).valorPago(pago)
                .formaPagamento(FormaPagamentoEnum.DINHEIRO).dataVencimento(vencimento).parcelaAtual(parcela).numeroParcelas(1)
                .status(StatusFinanceiroEnum.PENDENTE).createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private AsaasCobrancaPaciente cobranca(ContaReceber conta, String paymentId, StatusCobrancaAsaasEnum status, LocalDateTime criadaEm) {
        AsaasCobrancaPaciente c = AsaasCobrancaPaciente.builder().clinicaId(conta.getClinicaId()).contaReceberId(conta.getId())
                .pacienteId(conta.getPacienteId()).asaasPaymentId(paymentId).tipo(TipoCobrancaAsaasEnum.PIX)
                .valor(new BigDecimal("100.00")).vencimento(conta.getDataVencimento())
                .invoiceUrl(paymentId == null ? null : "https://www.asaas.com/i/" + paymentId)
                .createdAt(criadaEm).updatedAt(criadaEm).build();
        c.mudarStatus(status);
        return cobrancaPacienteRepository.save(c);
    }

    // ───────────── gerar contas a receber do procedimento ─────────────

    @Test
    void procedimentoSemData_GeraAsParcelas_GravaADataNoProcedimento_ESemTocarNoAsaas() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        LocalDate data = hoje.plusDays(5);

        MockHttpServletResponse r = gerarContas(dono, p.getId(), data);

        assertEquals(201, r.getStatus(), r.getContentAsString());
        assertEquals(3, json(r).size());
        List<ContaReceber> contas = contasDo(p);
        assertEquals(3, contas.size());
        for (int i = 0; i < 3; i++) {
            ContaReceber c = contas.get(i);
            assertEquals(100.0, c.getValorTotal(), 0.001);
            assertEquals(0.0, c.getValorPago(), 0.001);
            assertEquals(data.plusMonths(i), c.getDataVencimento());
            assertEquals("Procedimento Restauração em Resina · parcela " + (i + 1) + "/3", c.getDescricao());
            assertEquals(StatusFinanceiroEnum.PENDENTE, c.getStatus());
            assertEquals(FormaPagamentoEnum.DINHEIRO, c.getFormaPagamento());
            assertEquals(3, c.getNumeroParcelas());
        }
        Procedimento depois = procedimentoRepository.findById(p.getId()).orElseThrow();
        assertEquals(data, depois.getDataPrimeiroPagamento());
        assertFalse(documentoDo(p).containsKey("geracaoContasReceberEm"), "a trava é solta no fim");
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void duzentosEmTres_UltimaParcelaDescontaOCentavoQueSobra_EASomaBateComOProcedimento() throws Exception {
        Procedimento p = procedimento(paciente, b -> b.valor(200.0));
        assertEquals(201, gerarContas(dono, p.getId(), hoje.plusDays(5)).getStatus());
        assertArrayEquals(new double[]{66.67, 66.67, 66.66}, contasDo(p).stream().mapToDouble(ContaReceber::getValorTotal).toArray());
    }

    @Test
    void formaPrevistaDoProcedimento_VaiParaAsContas_NaGeracaoENaCriacao_SemElaDinheiro() throws Exception {
        Procedimento cartao = procedimento(paciente, b -> b.formaPagamento(FormaPagamentoEnum.CARTAO_CREDITO));
        assertEquals(201, gerarContas(dono, cartao.getId(), hoje.plusDays(5)).getStatus());
        assertTrue(contasDo(cartao).stream().allMatch(c -> c.getFormaPagamento() == FormaPagamentoEnum.CARTAO_CREDITO));

        String corpo = JSON.writeValueAsString(Map.of("pacienteId", paciente.getId(), "nomeProcedimento", "RESTAURACAO_RESINA",
                "valor", 100.0, "tipoPagamento", "A_VISTA", "formaPagamento", "PIX",
                "dataPrimeiroPagamento", hoje.plusDays(3).toString()));
        MockHttpServletResponse criado = chamar(HttpMethod.POST, "/api/procedimentos", dono, corpo);
        assertEquals(201, criado.getStatus(), criado.getContentAsString());
        assertEquals("PIX", json(criado).get("formaPagamento").asString());
        Procedimento peloCadastro = procedimentoRepository.findById(json(criado).get("id").asString()).orElseThrow();
        assertEquals(FormaPagamentoEnum.PIX, contasDo(peloCadastro).get(0).getFormaPagamento());

        Procedimento semForma = procedimento(paciente, b -> {});
        assertEquals(201, gerarContas(dono, semForma.getId(), hoje.plusDays(5)).getStatus());
        assertEquals(FormaPagamentoEnum.DINHEIRO, contasDo(semForma).get(0).getFormaPagamento());
    }

    @Test
    void edicaoDoProcedimento_SemOCampoMantemAForma_ComOCampoTroca() throws Exception {
        Procedimento p = procedimento(paciente, b -> b.formaPagamento(FormaPagamentoEnum.PIX));
        Map<String, Object> edicao = new java.util.HashMap<>(Map.of("pacienteId", paciente.getId(),
                "nomeProcedimento", "RESTAURACAO_RESINA", "status", "ORCADO", "valor", 300.0, "tipoPagamento", "PARCELADO",
                "numeroParcelas", 3));

        assertEquals(200, chamar(HttpMethod.PUT, "/api/procedimentos/" + p.getId(), dono, JSON.writeValueAsString(edicao)).getStatus());
        assertEquals(FormaPagamentoEnum.PIX, procedimentoRepository.findById(p.getId()).orElseThrow().getFormaPagamento(),
                "a tela que ainda não manda o campo não apaga a forma");

        edicao.put("formaPagamento", "BOLETO");
        assertEquals(200, chamar(HttpMethod.PUT, "/api/procedimentos/" + p.getId(), dono, JSON.writeValueAsString(edicao)).getStatus());
        assertEquals(FormaPagamentoEnum.BOLETO, procedimentoRepository.findById(p.getId()).orElseThrow().getFormaPagamento());
    }

    @Test
    void agendamentoDeProcedimento_RepassaAFormaPrevista() throws Exception {
        Dentista novo = new Dentista();
        novo.setClinicaId(clinica.getId());
        novo.setNomeCompleto("Ana Lima");
        novo.setAtivo(true);
        Dentista dentista = mongoTemplate.save(novo);
        String corpo = JSON.writeValueAsString(Map.of("pacienteId", paciente.getId(), "dentistaId", dentista.getId(),
                "dataHoraInicio", "2030-03-12T10:00:00", "dataHoraFim", "2030-03-12T10:30:00", "status", "AGENDADO",
                "tipoAgendamento", "PROCEDIMENTO", "nomeProcedimento", "RESTAURACAO_RESINA", "valor", 200.0,
                "tipoPagamento", "A_VISTA", "formaPagamento", "CARTAO_DEBITO"));

        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/agendamentos", dono, corpo);

        assertEquals(201, r.getStatus(), r.getContentAsString());
        Procedimento gerado = procedimentoRepository.findById(json(r).get("procedimentoId").asString()).orElseThrow();
        assertEquals(FormaPagamentoEnum.CARTAO_DEBITO, gerado.getFormaPagamento());
    }

    @Test
    void semCorpo_UsaADataDoProcedimento_EDataDoPedidoValeSemSobrescreverADoProcedimento() throws Exception {
        LocalDate dataDoProcedimento = hoje.plusDays(3);
        Procedimento aVista = procedimento(paciente, b -> b.tipoPagamento(TipoPagamentoProcedimentoEnum.A_VISTA)
                .numeroParcelas(null).valor(180.0).dataPrimeiroPagamento(dataDoProcedimento));
        assertEquals(201, gerarContas(dono, aVista.getId(), null).getStatus());
        List<ContaReceber> contas = contasDo(aVista);
        assertEquals(1, contas.size());
        assertEquals(dataDoProcedimento, contas.get(0).getDataVencimento());
        assertEquals("Procedimento Restauração em Resina", contas.get(0).getDescricao());

        Procedimento outro = procedimento(paciente, b -> b.tipoPagamento(TipoPagamentoProcedimentoEnum.A_VISTA)
                .numeroParcelas(null).dataPrimeiroPagamento(dataDoProcedimento));
        assertEquals(201, gerarContas(dono, outro.getId(), hoje.plusDays(9)).getStatus());
        assertEquals(hoje.plusDays(9), contasDo(outro).get(0).getDataVencimento());
        assertEquals(dataDoProcedimento, procedimentoRepository.findById(outro.getId()).orElseThrow().getDataPrimeiroPagamento());
    }

    @Test
    void mesmaRegraDaCriacaoDoProcedimento() throws Exception {
        LocalDate data = hoje.plusDays(7);
        String corpo = JSON.writeValueAsString(Map.of("pacienteId", paciente.getId(), "nomeProcedimento", "RESTAURACAO_RESINA",
                "valor", 100.0, "tipoPagamento", "PARCELADO", "numeroParcelas", 3, "dataPrimeiroPagamento", data.toString()));
        MockHttpServletResponse criado = chamar(HttpMethod.POST, "/api/procedimentos", dono, corpo);
        assertEquals(201, criado.getStatus(), criado.getContentAsString());
        Procedimento peloCadastro = procedimentoRepository.findById(json(criado).get("id").asString()).orElseThrow();

        Procedimento semConta = procedimento(paciente, b -> b.valor(100.0));
        assertEquals(201, gerarContas(dono, semConta.getId(), data).getStatus());

        List<ContaReceber> a = contasDo(peloCadastro);
        List<ContaReceber> b = contasDo(semConta);
        assertEquals(3, a.size());
        assertEquals(a.size(), b.size());
        assertArrayEquals(new double[]{33.33, 33.33, 33.34}, a.stream().mapToDouble(ContaReceber::getValorTotal).toArray(),
                "a última parcela absorve o centavo que falta");
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i).getValorTotal(), b.get(i).getValorTotal(), "mesmos valores nos dois");
            assertEquals(a.get(i).getDataVencimento(), b.get(i).getDataVencimento());
            assertEquals(a.get(i).getDescricao(), b.get(i).getDescricao());
            assertEquals(a.get(i).getFormaPagamento(), b.get(i).getFormaPagamento());
            assertEquals(a.get(i).getTipoPagamento(), b.get(i).getTipoPagamento());
        }
        assertEquals(409, gerarContas(dono, peloCadastro.getId(), data).getStatus(), "o do cadastro já tem conta");
    }

    @Test
    void jaTemConta_409SemDuplicar_InclusiveContaPagaOuCancelada() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        assertEquals(201, gerarContas(dono, p.getId(), hoje).getStatus());
        erro(gerarContas(dono, p.getId(), hoje), 409, ProcedimentoService.MSG_JA_TEM_CONTA);
        assertEquals(3, contasDo(p).size());

        Procedimento q = procedimento(paciente, b -> {});
        ContaReceber cancelada = conta(paciente, q.getId(), 300.0, 0.0, hoje, 1);
        cancelada.setStatus(StatusFinanceiroEnum.CANCELADO);
        contaRepository.save(cancelada);
        erro(gerarContas(dono, q.getId(), hoje), 409, ProcedimentoService.MSG_JA_TEM_CONTA);
    }

    @Test
    void recusas_CanceladoConvenioSemValorSemData() throws Exception {
        erro(gerarContas(dono, procedimento(paciente, b -> b.status(StatusProcedimentoEnum.CANCELADO)).getId(), hoje),
                400, ProcedimentoService.MSG_PROCEDIMENTO_CANCELADO);

        Paciente conveniado = paciente(clinica, b -> b.tipoPaciente(Paciente.TipoPaciente.CONVENIO));
        erro(gerarContas(dono, procedimento(conveniado, b -> {}).getId(), hoje), 400, ProcedimentoService.MSG_PACIENTE_CONVENIO);

        erro(gerarContas(dono, procedimento(paciente, b -> b.valor(null)).getId(), hoje), 400, ProcedimentoService.MSG_SEM_VALOR);
        erro(gerarContas(dono, procedimento(paciente, b -> b.valor(0.0)).getId(), hoje), 400, ProcedimentoService.MSG_SEM_VALOR);

        MockHttpServletResponse semData = gerarContas(dono, procedimento(paciente, b -> {}).getId(), null);
        assertEquals(400, semData.getStatus());
        assertEquals(ProcedimentoService.MSG_SEM_DATA, json(semData).get("mensagem").get("dataPrimeiroVencimento").asString());

        assertEquals(0, contaRepository.findByClinicaIdAndPacienteId(clinica.getId(), paciente.getId()).size());
        assertEquals(0, contaRepository.findByClinicaIdAndPacienteId(clinica.getId(), conveniado.getId()).size());
    }

    @Test
    void outraClinicaOuPacienteInativo_404() throws Exception {
        Clinica outra = clinica();
        Procedimento alheio = procedimento(paciente(outra, b -> {}), b -> {});
        erro(gerarContas(dono, alheio.getId(), hoje), 404, "Procedimento não encontrado.");
        assertTrue(contasDo(alheio).isEmpty());

        Paciente inativo = paciente(clinica, b -> b.ativo(false));
        erro(gerarContas(dono, procedimento(inativo, b -> {}).getId(), hoje), 404, "Paciente não encontrado.");
    }

    @Test
    void travaRecenteDa409_TravaVelhaENovaGeracao() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        Query doProcedimento = Query.query(Criteria.where("id").is(p.getId()));
        mongoTemplate.updateFirst(doProcedimento, new Update().set("geracaoContasReceberEm", LocalDateTime.now()), Procedimento.class);
        erro(gerarContas(dono, p.getId(), hoje), 409, ProcedimentoService.MSG_GERANDO_CONTAS);
        assertTrue(contasDo(p).isEmpty());

        mongoTemplate.updateFirst(doProcedimento, new Update().set("geracaoContasReceberEm", LocalDateTime.now().minusMinutes(2)),
                Procedimento.class);
        assertEquals(201, gerarContas(dono, p.getId(), hoje).getStatus(), "pedido que caiu no meio não trava para sempre");
    }

    @Test
    void cliquesSimultaneos_GeramAsParcelasUmaVezSo() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Integer>> pedidos = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                pedidos.add(() -> gerarContas(dono, p.getId(), hoje).getStatus());
            }
            List<Integer> status = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(pedidos)) {
                status.add(f.get());
            }
            assertEquals(1, status.stream().filter(s -> s == 201).count(), status.toString());
            assertTrue(status.stream().allMatch(s -> s == 201 || s == 409), status.toString());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(3, contasDo(p).size());
    }

    @Test
    void permissaoDoFinanceiro_EValeEmQualquerPlano() throws Exception {
        assertEquals(201, gerarContas(comPermissoesDoCargo(clinica, RoleEnum.FINANCEIRO), procedimento(paciente, b -> {}).getId(), hoje).getStatus(),
                "o financeiro gera mesmo sem a permissão de procedimentos");
        assertEquals(403, gerarContas(comPermissoesDoCargo(clinica, RoleEnum.DENTISTA), procedimento(paciente, b -> {}).getId(), hoje).getStatus());
        assertEquals(403, gerarContas(comPermissoesDoCargo(clinica, RoleEnum.RECEPCIONISTA), procedimento(paciente, b -> {}).getId(), hoje).getStatus());

        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_start_" + start.getId(), HOJE.plusDays(20));
        Paciente doStart = paciente(start, b -> {});
        assertEquals(201, gerarContas(usuario(start, RoleEnum.PROPRIETARIO), procedimento(doStart, b -> {}).getId(), hoje).getStatus(),
                "fluxo manual: não depende do plano do Asaas");
    }

    // ───────────── trava e índice (revisão do incremento 4) ─────────────

    @Test
    void edicaoDoProcedimentoDuranteAGeracaoNaoApagaATrava_ECampoFicaForaDaApi() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        LocalDateTime trava = LocalDateTime.now().withNano(0);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(p.getId())), new Update().set("geracaoContasReceberEm", trava),
                Procedimento.class);

        String edicao = JSON.writeValueAsString(Map.of("pacienteId", paciente.getId(), "nomeProcedimento", "RESTAURACAO_RESINA",
                "status", "ORCADO", "valor", 300.0, "tipoPagamento", "PARCELADO", "numeroParcelas", 3,
                "descricao", "editado durante a geração"));
        MockHttpServletResponse put = chamar(HttpMethod.PUT, "/api/procedimentos/" + p.getId(), dono, edicao);
        assertEquals(200, put.getStatus(), put.getContentAsString());
        assertFalse(put.getContentAsString().contains("geracaoContasReceberEm"), "fora da API");
        assertNotNull(documentoDo(p).get("geracaoContasReceberEm"), "o save() da edição preserva a trava");
        erro(gerarContas(dono, p.getId(), hoje), 409, ProcedimentoService.MSG_GERANDO_CONTAS);

        String criacao = JSON.writeValueAsString(Map.of("pacienteId", paciente.getId(), "nomeProcedimento", "RESTAURACAO_RESINA",
                "valor", 100.0, "geracaoContasReceberEm", "2026-12-01T10:00:00"));
        MockHttpServletResponse criado = chamar(HttpMethod.POST, "/api/procedimentos", dono, criacao);
        assertEquals(201, criado.getStatus());
        Document novo = mongoTemplate.findById(new org.bson.types.ObjectId(json(criado).get("id").asString()), Document.class, "procedimentos");
        assertFalse(novo.containsKey("geracaoContasReceberEm"), "a API não grava a trava");
    }

    @Test
    void indiceUnicoBarraParcelaGeradaEmDobro_SemAtingirContasManuaisNemAEdicao() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        assertEquals(201, gerarContas(dono, p.getId(), hoje).getStatus());
        ContaReceber primeira = contasDo(p).get(0);
        assertEquals(p.getId(), primeira.getGeradaDoProcedimentoId());

        ContaReceber copia = ContaReceber.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId()).procedimentoId(p.getId())
                .geradaDoProcedimentoId(p.getId()).parcelaAtual(1).descricao("x").valorTotal(1.0)
                .formaPagamento(FormaPagamentoEnum.DINHEIRO).dataVencimento(hoje).build();
        assertThrows(DuplicateKeyException.class, () -> contaRepository.save(copia));

        conta(paciente, p.getId(), 10.0, 0.0, hoje, 1);
        conta(paciente, p.getId(), 10.0, 0.0, hoje, 1);

        String edicao = JSON.writeValueAsString(Map.of("pacienteId", paciente.getId(), "descricao", "Entrada combinada",
                "valorTotal", 120.0, "formaPagamento", "PIX", "dataVencimento", hoje.toString(), "status", "PENDENTE"));
        MockHttpServletResponse put = chamar(HttpMethod.PUT, "/api/contas-receber/" + primeira.getId(), dono, edicao);
        assertEquals(200, put.getStatus(), put.getContentAsString());
        assertFalse(put.getContentAsString().contains("geradaDoProcedimentoId"), "fora da API");
        assertEquals(p.getId(), recarregarConta(primeira).getGeradaDoProcedimentoId(), "a edição manual preserva a origem");

        Procedimento alheio = procedimento(paciente(clinica(), b -> {}), b -> {});
        String manual = JSON.writeValueAsString(Map.of("pacienteId", paciente.getId(), "descricao", "Manual",
                "valorTotal", 50.0, "formaPagamento", "PIX", "dataVencimento", hoje.toString(),
                "geradaDoProcedimentoId", alheio.getId(), "parcelaAtual", 1, "status", "PENDENTE"));
        MockHttpServletResponse criada = chamar(HttpMethod.POST, "/api/contas-receber", dono, manual);
        assertEquals(201, criada.getStatus(), criada.getContentAsString());
        assertNull(contaRepository.findById(json(criada).get("id").asString()).orElseThrow().getGeradaDoProcedimentoId(),
                "o cliente não grava a origem (nem de outra clínica)");
    }

    @Test
    void seATravaFalhar_OIndiceBarraADuplicacao_EDesfazAsParcelasDestePedido() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        doReturn(false).when(contaRepository).existsByClinicaIdAndProcedimentoId(any(), any());
        ContaReceber jaGerada = contaRepository.save(ContaReceber.builder().clinicaId(clinica.getId()).pacienteId(paciente.getId())
                .procedimentoId(p.getId()).geradaDoProcedimentoId(p.getId()).parcelaAtual(2).numeroParcelas(3)
                .descricao("Procedimento Restauração em Resina · parcela 2/3").valorTotal(100.0).valorPago(0.0)
                .formaPagamento(FormaPagamentoEnum.DINHEIRO).dataVencimento(hoje.plusMonths(1))
                .status(StatusFinanceiroEnum.PENDENTE).build());

        erro(gerarContas(dono, p.getId(), hoje), 409, ProcedimentoService.MSG_JA_TEM_CONTA);

        List<ContaReceber> contas = contasDo(p);
        assertEquals(1, contas.size(), "a parcela 1 gravada por este pedido foi desfeita");
        assertEquals(jaGerada.getId(), contas.get(0).getId());
        assertFalse(documentoDo(p).containsKey("geracaoContasReceberEm"));
    }

    @Test
    void pedidoLentoNaoSoltaATravaDeOutroPedido() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        LocalDateTime travaDoOutro = LocalDateTime.now().plusMinutes(5).withNano(0);
        doAnswer(inv -> {
            // Enquanto este pedido trabalha, a trava dele expira e outro pedido a assume
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(p.getId())),
                    new Update().set("geracaoContasReceberEm", travaDoOutro), Procedimento.class);
            return mongoTemplate.exists(Query.query(Criteria.where("clinicaId").is(inv.getArgument(0))
                    .and("procedimentoId").is(inv.getArgument(1))), ContaReceber.class);
        }).when(contaRepository).existsByClinicaIdAndProcedimentoId(any(), any());

        assertEquals(201, gerarContas(dono, p.getId(), hoje).getStatus());

        Object trava = documentoDo(p).get("geracaoContasReceberEm");
        assertNotNull(trava, "a trava do outro pedido continua");
        assertEquals(travaDoOutro, procedimentoRepository.findById(p.getId()).orElseThrow().getGeracaoContasReceberEm());
    }

    @Test
    void cancelamentoQueChegaAntesDaTravaVale() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        AtomicInteger leituras = new AtomicInteger();
        doAnswer(inv -> {
            java.util.Optional<Procedimento> lido = java.util.Optional.ofNullable(mongoTemplate.findOne(Query.query(
                    Criteria.where("id").is(inv.getArgument(0)).and("clinicaId").is(inv.getArgument(1))), Procedimento.class));
            if (leituras.incrementAndGet() == 1) {
                mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(p.getId())),
                        new Update().set("status", StatusProcedimentoEnum.CANCELADO), Procedimento.class);
            }
            return lido;
        }).when(procedimentoRepository).findByIdAndClinicaId(any(), any());

        erro(gerarContas(dono, p.getId(), hoje), 400, ProcedimentoService.MSG_PROCEDIMENTO_CANCELADO);
        assertTrue(contasDo(p).isEmpty());
    }

    // ───────────── contas do paciente com a cobrança ─────────────

    @Test
    void listaContasDoPacienteComACobrancaMaisRecente_OrdenadasPorVencimento_SemChamarOAsaas() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        ContaReceber depois = conta(paciente, p.getId(), 100.0, 0.0, hoje.plusDays(40), 2);
        ContaReceber antes = conta(paciente, p.getId(), 100.0, 30.0, hoje.plusDays(10), 1);
        ContaReceber avulsa = conta(paciente, null, 50.0, 0.0, hoje.plusDays(20), null);
        conta(paciente(clinica, b -> {}), null, 999.0, 0.0, hoje, null);
        cobranca(antes, "pay_velha", StatusCobrancaAsaasEnum.REMOVIDA, LocalDateTime.now().minusDays(2));
        cobranca(antes, "pay_nova", StatusCobrancaAsaasEnum.PENDENTE, LocalDateTime.now().minusHours(1));
        cobranca(depois, null, StatusCobrancaAsaasEnum.CRIANDO, LocalDateTime.now());

        MockHttpServletResponse r = get(FICHA + paciente.getId(), dono);

        assertEquals(200, r.getStatus(), r.getContentAsString());
        JsonNode lista = json(r);
        assertEquals(3, lista.size(), "só as contas deste paciente");
        assertEquals(antes.getId(), lista.get(0).get("contaReceberId").asString());
        assertEquals(avulsa.getId(), lista.get(1).get("contaReceberId").asString());
        assertEquals(depois.getId(), lista.get(2).get("contaReceberId").asString());

        JsonNode primeira = lista.get(0);
        assertEquals(p.getId(), primeira.get("procedimentoId").asString());
        assertEquals(70.0, primeira.get("saldo").asDouble(), 0.001);
        assertEquals("PENDENTE", primeira.get("cobranca").get("status").asString(), "a mais recente");
        assertEquals("https://www.asaas.com/i/pay_nova", primeira.get("cobranca").get("linkPagamento").asString());
        assertEquals("PIX", primeira.get("cobranca").get("tipo").asString());
        assertTrue(lista.get(1).get("cobranca").isNull(), "nunca teve cobrança");
        assertTrue(lista.get(2).get("cobranca").isNull(), "reserva interna não aparece");
        verifyNoInteractions(asaasClinica);
    }

    @Test
    void filtroPorProcedimento_PacienteSemConta_EOutraClinica404() throws Exception {
        Procedimento p = procedimento(paciente, b -> {});
        ContaReceber doProcedimento = conta(paciente, p.getId(), 100.0, 0.0, hoje, 1);
        conta(paciente, null, 50.0, 0.0, hoje, null);

        JsonNode filtrada = json(get(FICHA + paciente.getId() + "?procedimentoId=" + p.getId(), dono));
        assertEquals(1, filtrada.size());
        assertEquals(doProcedimento.getId(), filtrada.get(0).get("contaReceberId").asString());
        assertEquals(2, json(get(FICHA + paciente.getId() + "?procedimentoId=", dono)).size(), "filtro vazio = sem filtro");

        MockHttpServletResponse vazia = get(FICHA + paciente(clinica, b -> {}).getId(), dono);
        assertEquals(200, vazia.getStatus());
        assertEquals(0, json(vazia).size());

        erro(get(FICHA + paciente(clinica(), b -> {}).getId(), dono), 404, "Paciente não encontrado.");
    }

    @Test
    void semConexaoComOAsaas_ContinuaListandoOHistorico() throws Exception {
        ContaReceber conta = conta(paciente, null, 100.0, 100.0, hoje, null);
        AsaasCobrancaPaciente paga = cobranca(conta, "pay_paga", StatusCobrancaAsaasEnum.RECEBIDA, LocalDateTime.now());
        paga.setPagoEm(hoje);
        cobrancaPacienteRepository.save(paga);

        JsonNode lista = json(get(FICHA + paciente.getId(), dono));

        assertEquals("RECEBIDA", lista.get(0).get("cobranca").get("status").asString());
        assertEquals(hoje.toString(), lista.get(0).get("cobranca").get("pagoEm").asString());
        assertEquals(0.0, lista.get(0).get("saldo").asDouble(), 0.001);
    }

    @Test
    void fichaExigeFinanceiroEPlanoPro() throws Exception {
        assertEquals(403, get(FICHA + paciente.getId(), comPermissoesDoCargo(clinica, RoleEnum.DENTISTA)).getStatus());
        assertEquals(200, get(FICHA + paciente.getId(), comPermissoesDoCargo(clinica, RoleEnum.FINANCEIRO)).getStatus());

        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_start_" + start.getId(), HOJE.plusDays(20));
        MockHttpServletResponse r = get(FICHA + paciente(start, b -> {}).getId(), usuario(start, RoleEnum.PROPRIETARIO));
        assertEquals(403, r.getStatus());
        assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
    }
}
