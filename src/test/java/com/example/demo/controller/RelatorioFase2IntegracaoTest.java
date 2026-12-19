package com.example.demo.controller;

import com.example.demo.enums.CategoriaEstoqueEnum;
import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Estoque;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.service.RelatorioClinicaService;
import com.example.demo.service.RelatorioService;
import com.example.demo.util.FusoBrasil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.*;

/**
 * As 4 rotas da Fase 2 (docs/contrato-modulo-relatorios.md, seções 8 a 11) com o banco de verdade: contas, datas de
 * cadastro no dia de São Paulo e datas de parede no fuso da JVM (UTC na VPS, São Paulo no local), clínica, permissão e
 * plano. Hoje é 02/12/2026, ao meio-dia de São Paulo.
 */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_relatorios_fase2",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class RelatorioFase2IntegracaoTest extends AssinaturaTestBase {

    private static final String FORA = "Os relatórios avançados fazem parte do plano Pro. Mude de plano para usar este recurso.";
    private static final String SEM_PERMISSAO = "Sem permissão para acessar este recurso.";
    private static final List<String> ROTAS = List.of("/api/relatorios/procedimentos", "/api/relatorios/retencao",
            "/api/relatorios/origem-pacientes", "/api/relatorios/estoque");

    @Autowired RelatorioService relatorioService;
    @Autowired RelatorioClinicaService relatorioClinicaService;

    private final TimeZone fusoOriginal = TimeZone.getDefault();
    private Clinica pro;
    private Clinica outra;
    private User dono;
    private int sequencia;

    @BeforeEach
    void preparar() {
        Clock agora = Clock.fixed(HOJE.atTime(12, 0).atZone(FusoBrasil.ZONA).toInstant(), FusoBrasil.ZONA);
        ReflectionTestUtils.setField(relatorioService, "relogio", agora);
        ReflectionTestUtils.setField(relatorioClinicaService, "relogio", agora);
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
    }

    @AfterEach
    void restaurar() {
        ReflectionTestUtils.setField(relatorioService, "relogio", Clock.systemUTC());
        ReflectionTestUtils.setField(relatorioClinicaService, "relogio", Clock.systemUTC());
        TimeZone.setDefault(fusoOriginal);
    }

    // ───────────── montagem ─────────────

    /** Um carimbo do sistema (createdAt) no horário de São Paulo, gravado como a JVM grava LocalDateTime.now(). */
    private static LocalDateTime carimbo(LocalDateTime saoPaulo) {
        return LocalDateTime.ofInstant(saoPaulo.atZone(FusoBrasil.ZONA).toInstant(), ZoneId.systemDefault());
    }

    private void procedimento(Clinica c, NomeProcedimentoEnum nome, StatusProcedimentoEnum status, Double valor,
                              LocalDateTime criadoSaoPaulo, LocalDate realizado) {
        mongoTemplate.save(Procedimento.builder().clinicaId(c.getId()).pacienteId("p").nomeProcedimento(nome).status(status)
                .valor(valor).createdAt(carimbo(criadoSaoPaulo)).dataRealizacao(realizado).build());
    }

    private Paciente paciente(Clinica c, String nome, Paciente.ComoConheceu canal, LocalDateTime criadoSaoPaulo, boolean ativo) {
        return mongoTemplate.save(Paciente.builder().clinicaId(c.getId()).nomeCompleto(nome).comoConheceu(canal)
                .createdAt(carimbo(criadoSaoPaulo)).ativo(ativo).build());
    }

    private Paciente paciente(Clinica c, String nome) {
        return paciente(c, nome, null, LocalDateTime.of(2025, 1, 1, 10, 0), true);
    }

    private void agenda(Clinica c, String paciente, LocalDateTime inicio, StatusAgendamentoEnum status) {
        Agendamento a = new Agendamento();
        a.setClinicaId(c.getId());
        a.setDentistaId("d");
        a.setPacienteId(paciente);
        a.setDataHoraInicio(inicio);
        a.setDataHoraFim(inicio.plusMinutes(30));
        a.setStatus(status);
        mongoTemplate.save(a);
    }

    private void receber(Clinica c, String paciente, String valor, String liquido, LocalDate dia) {
        Recebimento r = Recebimento.builder().id("r" + (++sequencia)).valor(Double.valueOf(valor)).valorLiquido(Double.valueOf(liquido))
                .data(dia).forma(FormaPagamentoEnum.PIX).origem(OrigemRecebimentoEnum.MANUAL).build();
        mongoTemplate.save(ContaReceber.builder().clinicaId(c.getId()).pacienteId(paciente).descricao("c").valorTotal(Double.valueOf(valor))
                .valorPago(Double.valueOf(valor)).status(StatusFinanceiroEnum.PAGO).dataVencimento(dia).dataPagamento(dia)
                .recebimentos(new ArrayList<>(List.of(r))).build());
    }

    private Estoque item(Clinica c, String nome, CategoriaEstoqueEnum categoria, Integer atual, Integer minimo, Double valor,
                         LocalDate validade) {
        return mongoTemplate.save(Estoque.builder().clinicaId(c.getId()).nomeMaterial(nome).categoria(categoria).quantidadeAtual(atual)
                .quantidadeMinima(minimo).valorCompra(valor).dataValidade(validade).unidadeMedida("un").build());
    }

    private User com(Clinica c, PermissaoEnum... permissoes) {
        User u = usuario(c, RoleEnum.RECEPCIONISTA);
        u.setPermissoes(EnumSet.copyOf(Arrays.asList(permissoes)));
        return userRepository.save(u);
    }

    private JsonNode ok(String url, User ator) throws Exception {
        MockHttpServletResponse r = get(url, ator);
        assertEquals(200, r.getStatus(), url + " -> " + r.getContentAsString());
        return json(r);
    }

    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private static void valor(String esperado, JsonNode no) {
        assertNotNull(no);
        assertFalse(no.isNull(), "esperado " + esperado + ", veio null");
        assertEquals(0, new BigDecimal(esperado).compareTo(no.decimalValue()), "esperado " + esperado + ", veio " + no);
    }

    private static void nulo(JsonNode no) {
        assertTrue(no != null && no.isNull(), "esperado null, veio " + no);
    }

    private static String texto(JsonNode no) {
        return no.isNull() ? null : no.asString();
    }

    // ───────────── procedimentos ─────────────

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void procedimentos_ConversaoConcluidosEOrdem_PeloStatusAtual(String fuso) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        LocalDateTime dez = LocalDateTime.of(2026, 12, 1, 12, 0);
        NomeProcedimentoEnum resina = NomeProcedimentoEnum.RESTAURACAO_RESINA;
        procedimento(pro, resina, StatusProcedimentoEnum.ORCADO, 100.0, LocalDateTime.of(2026, 12, 1, 0, 10), null);
        procedimento(pro, resina, StatusProcedimentoEnum.AGENDADO, 200.0, dez, null);
        procedimento(pro, resina, StatusProcedimentoEnum.CONCLUIDO, 300.0, dez, LocalDate.of(2026, 12, 2));
        procedimento(pro, resina, StatusProcedimentoEnum.CANCELADO, 50.0, dez, null);
        procedimento(pro, resina, StatusProcedimentoEnum.CONCLUIDO, 40.0, dez, LocalDate.of(2026, 11, 30));
        // Cadastrado às 23h30 de 30/11 em São Paulo: fica em novembro em qualquer fuso da JVM
        procedimento(pro, resina, StatusProcedimentoEnum.AGENDADO, 999.0, LocalDateTime.of(2026, 11, 30, 23, 30), null);
        procedimento(pro, NomeProcedimentoEnum.PROFILAXIA, StatusProcedimentoEnum.EM_ANDAMENTO, 80.0, dez, null);
        procedimento(pro, NomeProcedimentoEnum.PROFILAXIA, StatusProcedimentoEnum.CONCLUIDO, 120.0, dez, null);
        procedimento(pro, NomeProcedimentoEnum.TRATAMENTO_CANAL_UNIRRADICULAR, StatusProcedimentoEnum.CONCLUIDO, 900.0,
                LocalDateTime.of(2026, 10, 5, 9, 0), LocalDate.of(2026, 12, 1));
        procedimento(pro, null, StatusProcedimentoEnum.ORCADO, null, dez, null);
        // Agendado com data de realização preenchida: não é concluído
        procedimento(pro, NomeProcedimentoEnum.TRATAMENTO_CANAL_UNIRRADICULAR, StatusProcedimentoEnum.AGENDADO, 777.0,
                LocalDateTime.of(2026, 10, 5, 9, 0), LocalDate.of(2026, 12, 1));
        procedimento(outra, resina, StatusProcedimentoEnum.CONCLUIDO, 5000.0, dez, LocalDate.of(2026, 12, 1));

        JsonNode r = ok("/api/relatorios/procedimentos", dono);
        assertEquals("2026-12-01", r.get("periodo").get("de").asString());
        assertEquals("2026-12-31", r.get("periodo").get("ate").asString());
        JsonNode t = r.get("totais");
        assertEquals(8, t.get("orcamentos").asLong());
        valor("890", t.get("valorOrcado"));
        assertEquals(5, t.get("convertidos").asLong());
        valor("740", t.get("valorConvertido"));
        valor("62.50", t.get("taxaConversao"));
        assertEquals(2, t.get("concluidos").asLong());
        valor("1200", t.get("valorConcluido"));
        assertEquals(1, t.get("concluidosSemData").asLong());
        List<String> status = new ArrayList<>();
        t.get("porStatus").forEach(s -> status.add(s.get("status").asString() + "=" + s.get("quantidade").asLong()));
        assertEquals(List.of("ORCADO=2", "AGENDADO=1", "EM_ANDAMENTO=1", "CONCLUIDO=3", "CANCELADO=1"), status);

        JsonNode linhas = r.get("procedimentos");
        List<String> ordem = new ArrayList<>();
        linhas.forEach(l -> ordem.add(texto(l.get("procedimento"))));
        assertEquals(Arrays.asList("RESTAURACAO_RESINA", "PROFILAXIA", null, "TRATAMENTO_CANAL_UNIRRADICULAR"), ordem);
        JsonNode linhaResina = linhas.get(0);
        assertEquals(5, linhaResina.get("orcamentos").asLong());
        valor("690", linhaResina.get("valorOrcado"));
        assertEquals(3, linhaResina.get("convertidos").asLong());
        valor("540", linhaResina.get("valorConvertido"));
        valor("60.00", linhaResina.get("taxaConversao"));
        assertEquals(1, linhaResina.get("concluidos").asLong());
        valor("300", linhaResina.get("valorConcluido"));
        valor("100.00", linhas.get(1).get("taxaConversao"));
        valor("0", linhas.get(2).get("valorOrcado"));
        JsonNode canal = linhas.get(3);
        assertEquals(0, canal.get("orcamentos").asLong());
        nulo(canal.get("taxaConversao"));
        valor("900", canal.get("valorConcluido"));

        JsonNode novembro = ok("/api/relatorios/procedimentos?de=2026-11-01&ate=2026-11-30", dono);
        assertEquals(1, novembro.get("totais").get("orcamentos").asLong());
        valor("999", novembro.get("totais").get("valorOrcado"));
        assertEquals(1, novembro.get("totais").get("concluidos").asLong());
        valor("40", novembro.get("totais").get("valorConcluido"));
    }

    // ───────────── retenção ─────────────

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void retencao_AtendidosRetornoEInativosAcionaveis(String fuso) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        Paciente p1 = paciente(pro, "Ana");
        Paciente p2 = paciente(pro, "Bruno");
        agenda(pro, p1.getId(), LocalDateTime.of(2026, 12, 1, 9, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, p1.getId(), LocalDateTime.of(2026, 12, 2, 8, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, p2.getId(), LocalDateTime.of(2026, 12, 1, 0, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, p2.getId(), LocalDateTime.of(2026, 11, 30, 23, 30), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, p2.getId(), LocalDateTime.of(2026, 12, 2, 9, 0), StatusAgendamentoEnum.FALTOU);
        agenda(pro, null, LocalDateTime.of(2026, 12, 1, 10, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(outra, p1.getId(), LocalDateTime.of(2026, 12, 1, 11, 0), StatusAgendamentoEnum.REALIZADO);

        Paciente a = paciente(pro, "A antes do limite");
        agenda(pro, a.getId(), LocalDateTime.of(2026, 1, 10, 9, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, a.getId(), LocalDateTime.of(2026, 6, 1, 23, 30), StatusAgendamentoEnum.REALIZADO);
        Paciente b = paciente(pro, "B no limite");
        agenda(pro, b.getId(), LocalDateTime.of(2026, 6, 2, 0, 0), StatusAgendamentoEnum.REALIZADO);
        Paciente c = paciente(pro, "C já agendado");
        agenda(pro, c.getId(), LocalDateTime.of(2026, 3, 1, 9, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, c.getId(), LocalDateTime.of(2026, 12, 20, 9, 0), StatusAgendamentoEnum.AGENDADO);
        Paciente d = paciente(pro, "D cancelou");
        agenda(pro, d.getId(), LocalDateTime.of(2026, 5, 1, 9, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, d.getId(), LocalDateTime.of(2026, 12, 20, 9, 0), StatusAgendamentoEnum.CANCELADO);
        Paciente e = paciente(pro, "E inativado", null, LocalDateTime.of(2025, 1, 1, 10, 0), false);
        agenda(pro, e.getId(), LocalDateTime.of(2026, 4, 1, 9, 0), StatusAgendamentoEnum.REALIZADO);
        Paciente f = paciente(pro, "F agendado no passado");
        agenda(pro, f.getId(), LocalDateTime.of(2026, 2, 1, 9, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, f.getId(), LocalDateTime.of(2026, 11, 1, 9, 0), StatusAgendamentoEnum.AGENDADO);
        Paciente g = paciente(pro, "G nunca atendido");
        agenda(pro, g.getId(), LocalDateTime.of(2025, 1, 1, 9, 0), StatusAgendamentoEnum.FALTOU);
        Paciente h = paciente(pro, "H em atendimento hoje");
        agenda(pro, h.getId(), LocalDateTime.of(2026, 5, 15, 9, 0), StatusAgendamentoEnum.REALIZADO);
        agenda(pro, h.getId(), LocalDateTime.of(2026, 12, 2, 8, 0), StatusAgendamentoEnum.EM_ATENDIMENTO);
        Paciente i = paciente(pro, "I há mais de um ano");
        agenda(pro, i.getId(), LocalDateTime.of(2025, 11, 30, 1, 0), StatusAgendamentoEnum.REALIZADO);
        Paciente deOutra = paciente(outra, "Outra clínica");
        agenda(outra, deOutra.getId(), LocalDateTime.of(2025, 1, 1, 9, 0), StatusAgendamentoEnum.REALIZADO);

        JsonNode r = ok("/api/relatorios/retencao", dono);
        JsonNode t = r.get("totais");
        assertEquals(2, t.get("pacientesAtendidos").asLong());
        assertEquals(3, t.get("consultasRealizadas").asLong());
        assertEquals(1, t.get("pacientesComRetorno").asLong());
        valor("50.00", t.get("taxaRetorno"));
        assertEquals(6, r.get("semConsultaHa").asInt());
        assertEquals("2026-06-02", r.get("semConsultaDesde").asString());
        assertEquals("2026-12-02", r.get("hoje").asString());

        JsonNode inativos = r.get("inativos");
        List<String> nomes = new ArrayList<>();
        inativos.get("itens").forEach(x -> nomes.add(x.get("pacienteNome").asString()));
        assertEquals(List.of("A antes do limite", "D cancelou", "F agendado no passado", "I há mais de um ano"), nomes);
        assertEquals(4, inativos.get("totalItens").asLong());
        JsonNode primeiro = inativos.get("itens").get(0);
        assertEquals(a.getId(), primeiro.get("pacienteId").asString());
        assertEquals("2026-06-01", primeiro.get("ultimaConsulta").asString());
        assertEquals(184, primeiro.get("diasSemConsulta").asLong());
        assertEquals(2, primeiro.get("consultasRealizadas").asLong());

        JsonNode pagina = ok("/api/relatorios/retencao?pagina=1&tamanho=2", dono).get("inativos");
        assertEquals(2, pagina.get("itens").size());
        assertEquals(f.getId(), pagina.get("itens").get(0).get("pacienteId").asString());
        assertEquals(2, pagina.get("totalPaginas").asLong());
        assertEquals(0, ok("/api/relatorios/retencao?pagina=2&tamanho=2", dono).get("inativos").get("itens").size());

        JsonNode umAno = ok("/api/relatorios/retencao?semConsultaHa=12", dono);
        assertEquals("2025-12-02", umAno.get("semConsultaDesde").asString());
        assertEquals(1, umAno.get("inativos").get("totalItens").asLong());
        assertEquals(i.getId(), umAno.get("inativos").get("itens").get(0).get("pacienteId").asString());
        assertEquals("2025-11-30", umAno.get("inativos").get("itens").get(0).get("ultimaConsulta").asString(), "o dia que a agenda mostra");

        JsonNode novembro = ok("/api/relatorios/retencao?de=2026-11-01&ate=2026-11-30", dono).get("totais");
        assertEquals(1, novembro.get("pacientesAtendidos").asLong());
        nulo(ok("/api/relatorios/retencao?de=2026-10-01&ate=2026-10-31", dono).get("totais").get("taxaRetorno"));
    }

    // ───────────── origem de pacientes ─────────────

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void origem_NovosPorCanalEReceitaQueFechaComOFaturamento(String fuso) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        Paciente n1 = paciente(pro, "N1", Paciente.ComoConheceu.INDICACAO, LocalDateTime.of(2026, 12, 1, 0, 10), true);
        Paciente n2 = paciente(pro, "N2", Paciente.ComoConheceu.INSTAGRAM, LocalDateTime.of(2026, 12, 2, 11, 0), true);
        Paciente n3 = paciente(pro, "N3", null, LocalDateTime.of(2026, 12, 1, 15, 0), true);
        Paciente n4 = paciente(pro, "N4 inativado", Paciente.ComoConheceu.INDICACAO, LocalDateTime.of(2026, 12, 1, 15, 0), false);
        Paciente antigo = paciente(pro, "Antigo", Paciente.ComoConheceu.GOOGLE, LocalDateTime.of(2026, 11, 30, 23, 30), true);
        Paciente deOutra = paciente(outra, "Outra", Paciente.ComoConheceu.GOOGLE, LocalDateTime.of(2026, 12, 1, 10, 0), true);
        LocalDate dia = LocalDate.of(2026, 12, 1);
        receber(pro, n1.getId(), "100", "98", dia);
        receber(pro, n4.getId(), "20", "20", dia);
        receber(pro, antigo.getId(), "200", "200", dia);
        receber(pro, n3.getId(), "50", "50", dia);
        receber(pro, null, "30", "30", dia);
        receber(pro, deOutra.getId(), "10", "10", dia);
        receber(pro, n1.getId(), "500", "500", LocalDate.of(2026, 11, 30));
        receber(outra, deOutra.getId(), "700", "700", dia);
        // Paga antes de existir o histórico de recebimentos: conta no dia do pagamento
        mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId(n2.getId()).descricao("c").valorTotal(15.0)
                .valorPago(15.0).status(StatusFinanceiroEnum.PAGO).dataVencimento(dia).dataPagamento(dia).build());

        JsonNode r = ok("/api/relatorios/origem-pacientes", dono);
        assertTrue(r.get("receitaVisivel").asBoolean());
        JsonNode t = r.get("totais");
        assertEquals(3, t.get("novosPacientes").asLong());
        assertEquals(6, t.get("pacientesPagantes").asLong());
        valor("423", t.get("receitaLiquida"));
        valor("163", t.get("receitaLiquidaNovos"));
        valor(t.get("receitaLiquida").decimalValue().toPlainString(),
                ok("/api/relatorios/faturamento", dono).get("totais").get("receitaLiquida"));

        JsonNode canais = r.get("canais");
        List<String> ordem = new ArrayList<>();
        canais.forEach(c -> ordem.add(c.get("canal").asString()));
        assertEquals(List.of("INDICACAO", "INSTAGRAM", "GOOGLE", "OUTRO", "NAO_INFORMADO"), ordem);
        JsonNode indicacao = canais.get(0);
        assertEquals(1, indicacao.get("novosPacientes").asLong());
        valor("33.33", indicacao.get("participacaoNovos"));
        assertEquals(2, indicacao.get("pacientesPagantes").asLong());
        valor("118", indicacao.get("receitaLiquida"));
        valor("98", indicacao.get("receitaLiquidaNovos"));
        valor("27.90", indicacao.get("participacaoReceita"));
        JsonNode instagram = canais.get(1);
        assertEquals(1, instagram.get("novosPacientes").asLong());
        valor("15", instagram.get("receitaLiquida"));
        valor("15", instagram.get("receitaLiquidaNovos"));
        assertEquals(1, instagram.get("pacientesPagantes").asLong());
        JsonNode google = canais.get(2);
        assertEquals(0, google.get("novosPacientes").asLong());
        valor("0.00", google.get("participacaoNovos"));
        valor("200", google.get("receitaLiquida"));
        valor("0", google.get("receitaLiquidaNovos"));
        JsonNode naoInformado = canais.get(4);
        assertEquals(1, naoInformado.get("novosPacientes").asLong());
        assertEquals(2, naoInformado.get("pacientesPagantes").asLong(), "conta sem paciente não é pagante; paciente de outra clínica é");
        valor("90", naoInformado.get("receitaLiquida"));
        valor("50", naoInformado.get("receitaLiquidaNovos"));

        JsonNode novembro = ok("/api/relatorios/origem-pacientes?de=2026-11-01&ate=2026-11-30", dono);
        assertEquals(1, novembro.get("totais").get("novosPacientes").asLong());
        assertEquals(1, novembro.get("canais").get(2).get("novosPacientes").asLong());
        valor("500", novembro.get("canais").get(0).get("receitaLiquida"));
        valor("0", novembro.get("canais").get(0).get("receitaLiquidaNovos"));
    }

    @Test
    void origem_SemPermissaoFinanceira_OmiteOsValores() throws Exception {
        Paciente n1 = paciente(pro, "N1", Paciente.ComoConheceu.GOOGLE, LocalDateTime.of(2026, 12, 1, 10, 0), true);
        receber(pro, n1.getId(), "100", "100", LocalDate.of(2026, 12, 1));
        JsonNode r = ok("/api/relatorios/origem-pacientes", com(pro, PermissaoEnum.PACIENTES));
        assertFalse(r.get("receitaVisivel").asBoolean());
        assertEquals(1, r.get("totais").get("novosPacientes").asLong());
        for (String campo : List.of("pacientesPagantes", "receitaLiquida", "receitaLiquidaNovos")) {
            nulo(r.get("totais").get(campo));
        }
        for (JsonNode canal : r.get("canais")) {
            for (String campo : List.of("pacientesPagantes", "receitaLiquida", "receitaLiquidaNovos", "participacaoReceita")) {
                nulo(canal.get(campo));
            }
        }
        assertEquals(1, r.get("canais").get(2).get("novosPacientes").asLong());
        valor("100.00", r.get("canais").get(2).get("participacaoNovos"));
        valor("100", ok("/api/relatorios/origem-pacientes", com(pro, PermissaoEnum.PACIENTES, PermissaoEnum.AUDITORIA_FINANCEIRA))
                .get("canais").get(2).get("receitaLiquida"));
    }

    /** Valor de "Como conheceu" que não existe mais no cadastro (gravado por versão antiga): conta como não informado. */
    @Test
    void origem_CanalForaDoCadastro_ContaComoNaoInformado() throws Exception {
        org.bson.types.ObjectId id = new org.bson.types.ObjectId();
        mongoTemplate.getCollection("pacientes").insertOne(new org.bson.Document("_id", id).append("clinicaId", pro.getId())
                .append("nomeCompleto", "Antigo canal").append("comoConheceu", "TIKTOK").append("ativo", true)
                .append("createdAt", java.util.Date.from(LocalDateTime.of(2026, 12, 1, 10, 0).atZone(FusoBrasil.ZONA).toInstant())));
        receber(pro, id.toHexString(), "40", "40", LocalDate.of(2026, 12, 1));
        JsonNode canais = ok("/api/relatorios/origem-pacientes", dono).get("canais");
        JsonNode naoInformado = canais.get(4);
        assertEquals("NAO_INFORMADO", naoInformado.get("canal").asString());
        assertEquals(1, naoInformado.get("novosPacientes").asLong());
        valor("40", naoInformado.get("receitaLiquida"));
        assertEquals(0, canais.get(3).get("novosPacientes").asLong());
    }

    // ───────────── estoque ─────────────

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/Sao_Paulo"})
    void estoque_ValorImobilizadoMinimoEValidade(String fuso) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(fuso));
        item(pro, "Agulha", CategoriaEstoqueEnum.DESCARTAVEL, 10, 5, 2.50, HOJE.minusDays(1));
        item(pro, "Luva", CategoriaEstoqueEnum.EPI, 2, 10, 30.0, HOJE.plusDays(30));
        item(pro, "Máscara", CategoriaEstoqueEnum.EPI, 5, 5, 1.10, HOJE.plusDays(31));
        item(pro, "Sem categoria", null, -3, null, 10.0, HOJE.plusDays(90));
        item(pro, "Remédio", CategoriaEstoqueEnum.MEDICAMENTO, 4, 1, null, HOJE.plusDays(91));
        // 0,29 × 100 = 28,999...: em centavos, 29 por unidade
        item(pro, "Anestésico", CategoriaEstoqueEnum.ANESTESICO, 3, 0, 0.29, null);
        item(pro, "álcool", CategoriaEstoqueEnum.LIMPEZA, 1, 0, 7.0, HOJE);
        item(outra, "Da outra", CategoriaEstoqueEnum.EPI, 0, 10, 99.0, HOJE.minusDays(10));

        JsonNode r = ok("/api/relatorios/estoque", dono);
        assertEquals("2026-12-02", r.get("hoje").asString());
        JsonNode t = r.get("totais");
        assertEquals(7, t.get("itens").asLong());
        valor("98.37", t.get("valorImobilizado"));
        assertEquals(3, t.get("abaixoDoMinimo").asLong());
        assertEquals(1, t.get("vencidos").asLong());
        assertEquals(4, t.get("aVencerEm90Dias").asLong());

        List<String> faixas = new ArrayList<>();
        r.get("validade").forEach(f -> faixas.add(f.get("faixa").asString() + "=" + f.get("itens").asLong() + "/"
                + f.get("valorImobilizado").decimalValue().stripTrailingZeros().toPlainString()));
        assertEquals(List.of("VENCIDO=1/25", "ATE_30=2/67", "31_60=1/5.5", "61_90=1/0"), faixas);

        JsonNode categorias = r.get("porCategoria");
        assertEquals(CategoriaEstoqueEnum.values().length, categorias.size());
        assertEquals("DESCARTAVEL", categorias.get(0).get("categoria").asString());
        valor("25.41", categorias.get(0).get("participacao"));
        JsonNode epi = categorias.get(CategoriaEstoqueEnum.EPI.ordinal());
        assertEquals(2, epi.get("itens").asLong());
        valor("65.50", epi.get("valorImobilizado"));
        valor("66.59", epi.get("participacao"));
        valor("0.87", categorias.get(CategoriaEstoqueEnum.ANESTESICO.ordinal()).get("valorImobilizado"));
        assertEquals(1, categorias.get(CategoriaEstoqueEnum.OUTRO.ordinal()).get("itens").asLong());
        assertEquals(0, categorias.get(CategoriaEstoqueEnum.INSTRUMENTO.ordinal()).get("itens").asLong());
        valor("0.00", categorias.get(CategoriaEstoqueEnum.INSTRUMENTO.ordinal()).get("participacao"));

        List<String> abaixo = new ArrayList<>();
        r.get("abaixoDoMinimo").get("itens").forEach(x -> abaixo.add(x.get("nomeMaterial").asString()));
        assertEquals(List.of("Sem categoria", "Luva", "Máscara"), abaixo);
        assertEquals(3, r.get("abaixoDoMinimo").get("total").asLong());
        JsonNode semCategoria = r.get("abaixoDoMinimo").get("itens").get(0);
        assertEquals("OUTRO", semCategoria.get("categoria").asString());
        valor("0", semCategoria.get("valorImobilizado"));

        List<String> validade = new ArrayList<>();
        r.get("validadeProxima").get("itens").forEach(x -> validade.add(x.get("nomeMaterial").asString() + "@" + x.get("diasParaVencer").asLong()));
        assertEquals(List.of("Agulha@-1", "álcool@0", "Luva@30", "Máscara@31", "Sem categoria@90"), validade);
        assertEquals("2026-12-01", r.get("validadeProxima").get("itens").get(0).get("dataValidade").asString());
    }

    @Test
    void estoque_ListasLimitadasA200ComOTotalCompleto() throws Exception {
        List<Estoque> itens = new ArrayList<>();
        for (int n = 0; n < 201; n++) {
            itens.add(Estoque.builder().clinicaId(pro.getId()).nomeMaterial(String.format("Item %03d", n)).quantidadeAtual(0)
                    .quantidadeMinima(1).valorCompra(1.0).dataValidade(HOJE.plusDays(n % 90)).build());
        }
        mongoTemplate.insertAll(itens);
        JsonNode r = ok("/api/relatorios/estoque", dono);
        assertEquals(200, r.get("abaixoDoMinimo").get("itens").size());
        assertEquals(201, r.get("abaixoDoMinimo").get("total").asLong());
        assertEquals(200, r.get("validadeProxima").get("itens").size());
        assertEquals(201, r.get("validadeProxima").get("total").asLong());
        assertEquals("Item 000", r.get("abaixoDoMinimo").get("itens").get(0).get("nomeMaterial").asString());
    }

    // ───────────── permissão, plano, clínica sem dados e validação ─────────────

    @Test
    void permissao_CadaRotaComASuaPermissao() throws Exception {
        User soPacientes = com(pro, PermissaoEnum.PACIENTES);
        User soAgenda = com(pro, PermissaoEnum.AGENDAMENTOS);
        User pacientesEAgenda = com(pro, PermissaoEnum.PACIENTES, PermissaoEnum.AGENDAMENTOS);
        User soProcedimentos = com(pro, PermissaoEnum.PROCEDIMENTOS);
        User soEstoque = com(pro, PermissaoEnum.ESTOQUE);
        User soFinanceiro = com(pro, PermissaoEnum.AUDITORIA_FINANCEIRA);

        ok("/api/relatorios/procedimentos", soProcedimentos);
        ok("/api/relatorios/retencao", pacientesEAgenda);
        ok("/api/relatorios/origem-pacientes", soPacientes);
        ok("/api/relatorios/estoque", soEstoque);

        List<Object[]> negados = List.of(
                new Object[]{"/api/relatorios/procedimentos", List.of(soPacientes, soEstoque, soFinanceiro)},
                new Object[]{"/api/relatorios/retencao", List.of(soPacientes, soAgenda, soFinanceiro)},
                new Object[]{"/api/relatorios/origem-pacientes", List.of(soAgenda, soEstoque, soFinanceiro)},
                new Object[]{"/api/relatorios/estoque", List.of(soPacientes, soProcedimentos, soFinanceiro)});
        for (Object[] caso : negados) {
            @SuppressWarnings("unchecked")
            List<User> quem = (List<User>) caso[1];
            for (User u : quem) {
                MockHttpServletResponse r = get((String) caso[0], u);
                assertEquals(403, r.getStatus(), caso[0] + " " + u.getPermissoes());
                assertEquals(SEM_PERMISSAO, json(r).get("mensagem").asString());
            }
        }
        // As rotas novas não abrem nada além delas: subcaminho e financeiro continuam pedindo o financeiro
        assertEquals(403, get("/api/relatorios/estoque/itens", soEstoque).getStatus());
        assertEquals(403, get("/api/relatorios/faturamento", pacientesEAgenda).getStatus());
    }

    @Test
    void start_AsQuatroRotasForaDoPlano_MasterLiberado() throws Exception {
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(10));
        User donoStart = usuario(start, RoleEnum.PROPRIETARIO);
        for (String rota : ROTAS) {
            MockHttpServletResponse r = get(rota, donoStart);
            assertEquals(403, r.getStatus(), rota + " " + r.getContentAsString());
            assertEquals("FORA_DO_PLANO", json(r).get("codigo").asString());
            assertEquals(FORA, json(r).get("mensagem").asString());
        }
        Clinica master = clinica();
        ativa(master, PlanoEnum.MASTER, CicloAssinaturaEnum.MENSAL, "sub_" + master.getId(), HOJE.plusDays(10));
        User donoMaster = usuario(master, RoleEnum.PROPRIETARIO);
        for (String rota : ROTAS) {
            ok(rota, donoMaster);
        }
    }

    @Test
    void clinicaSemDados_TudoZeradoSemErro() throws Exception {
        JsonNode p = ok("/api/relatorios/procedimentos", dono);
        assertEquals(0, p.get("totais").get("orcamentos").asLong());
        valor("0", p.get("totais").get("valorOrcado"));
        nulo(p.get("totais").get("taxaConversao"));
        assertEquals(5, p.get("totais").get("porStatus").size());
        assertEquals(0, p.get("procedimentos").size());

        JsonNode r = ok("/api/relatorios/retencao", dono);
        assertEquals(0, r.get("totais").get("pacientesAtendidos").asLong());
        nulo(r.get("totais").get("taxaRetorno"));
        assertEquals(0, r.get("inativos").get("itens").size());
        assertEquals(0, r.get("inativos").get("totalPaginas").asLong());

        JsonNode o = ok("/api/relatorios/origem-pacientes", dono);
        assertEquals(5, o.get("canais").size());
        valor("0", o.get("totais").get("receitaLiquida"));
        for (JsonNode canal : o.get("canais")) {
            nulo(canal.get("participacaoNovos"));
            nulo(canal.get("participacaoReceita"));
        }

        JsonNode e = ok("/api/relatorios/estoque", dono);
        assertEquals(0, e.get("totais").get("itens").asLong());
        valor("0", e.get("totais").get("valorImobilizado"));
        assertEquals(CategoriaEstoqueEnum.values().length, e.get("porCategoria").size());
        nulo(e.get("porCategoria").get(0).get("participacao"));
        assertEquals(4, e.get("validade").size());
        assertEquals(0, e.get("abaixoDoMinimo").get("itens").size());
    }

    @Test
    void validacao_DatasTetoPaginaEOpcoes() throws Exception {
        for (String rota : List.of("/api/relatorios/procedimentos", "/api/relatorios/retencao", "/api/relatorios/origem-pacientes")) {
            campo(get(rota + "?de=2026-12-01", dono), "ate", "Informe a data inicial e a data final.");
            campo(get(rota + "?de=2026-12-10&ate=2026-12-01", dono), "ate", "A data final não pode ser antes da inicial.");
            campo(get(rota + "?de=2021-12-01&ate=2026-12-31", dono), "ate", "O período vai até 60 meses. Escolha um período menor.");
            ok(rota + "?de=2022-01-01&ate=2026-12-31", dono);
            campo(get(rota + "?de=2026-13-01&ate=2026-12-31", dono), "de", "Data inválida. Use o formato AAAA-MM-DD.");
        }
        String retencao = "/api/relatorios/retencao";
        campo(get(retencao + "?semConsultaHa=3", dono), "semConsultaHa", "Valor inválido. Use 6 ou 12.");
        campo(get(retencao + "?pagina=-1", dono), "pagina", "A página vai de 0 a 10000.");
        campo(get(retencao + "?pagina=10001", dono), "pagina", "A página vai de 0 a 10000.");
        campo(get(retencao + "?tamanho=0", dono), "tamanho", "O tamanho da página vai de 1 a 100.");
        campo(get(retencao + "?tamanho=101", dono), "tamanho", "O tamanho da página vai de 1 a 100.");
        ok(retencao + "?pagina=10000&tamanho=100&semConsultaHa=12", dono);
    }
}
