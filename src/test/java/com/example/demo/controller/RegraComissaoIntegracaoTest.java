package com.example.demo.controller;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.EspecialidadeEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.SexoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Dentista;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.service.ComissaoService;
import com.example.demo.util.FusoBrasil;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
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
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertNull;
import tools.jackson.databind.JsonNode;

/** Remuneração de dentistas, etapa 2 (contrato, seções 30 a 33): regras por especialidade e por procedimento. */
@SpringBootTest(properties = {"spring.mongodb.uri=mongodb://localhost:27017/tmp_teste_regras_comissao",
        "asaas.webhook-token=" + AssinaturaTestBase.TOKEN_WEBHOOK})
@AutoConfigureMockMvc
@EnabledIf("com.example.demo.controller.AssinaturaTestBase#mongoLocalDisponivel")
class RegraComissaoIntegracaoTest extends AssinaturaTestBase {

    private static final LocalDate HOJE = LocalDate.of(2026, 12, 2);
    private static final String COMISSOES = "/api/relatorios/comissoes";

    @Autowired ComissaoService comissaoService;

    private Clinica pro;
    private User dono;
    private User financeiro;
    private Dentista ana;
    private Dentista bruno;
    private Paciente maria;

    @BeforeEach
    void preparar() {
        Clock relogio = Clock.fixed(HOJE.atTime(12, 0).atZone(FusoBrasil.ZONA).toInstant(), FusoBrasil.ZONA);
        ReflectionTestUtils.setField(comissaoService, "relogio", relogio);
        pro = clinica();
        ativa(pro, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + pro.getId(), HOJE.plusDays(10));
        dono = usuario(pro, RoleEnum.PROPRIETARIO);
        financeiro = com(pro, RoleEnum.RECEPCIONISTA, PermissaoEnum.AUDITORIA_FINANCEIRA);
        ana = dentista(pro, "Ana Lima", 40.0);
        bruno = dentista(pro, "Bruno Alves", null);
        maria = mongoTemplate.save(Paciente.builder().clinicaId(pro.getId()).nomeCompleto("Maria Souza").ativo(true).build());
    }

    @AfterEach
    void restaurar() {
        ReflectionTestUtils.setField(comissaoService, "relogio", Clock.systemUTC());
    }

    private Dentista dentista(Clinica c, String nome, Double percentual) {
        Dentista d = new Dentista();
        d.setClinicaId(c.getId());
        d.setNomeCompleto(nome);
        d.setCro("CRO-" + UUID.randomUUID().toString().substring(0, 6));
        d.setSexo(SexoEnum.FEMININO);
        d.setAtivo(true);
        d.setPercentualComissaoPadrao(percentual);
        return mongoTemplate.save(d);
    }

    private User com(Clinica c, RoleEnum role, PermissaoEnum... permissoes) {
        User u = usuario(c, role);
        u.setPermissoes(EnumSet.copyOf(Arrays.asList(permissoes)));
        return userRepository.save(u);
    }

    private MockHttpServletResponse regras(Dentista d, User quem, String regras) throws Exception {
        return chamar(HttpMethod.PUT, COMISSOES + "/dentistas/" + d.getId() + "/regras", quem, "{\"regras\":[" + regras + "]}");
    }

    private void regrasDaAna() throws Exception {
        MockHttpServletResponse r = regras(ana, dono, "{\"escopo\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"RETRATAMENTO_CANAL\",\"percentual\":50},"
                + "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ENDODONTIA\",\"percentual\":30},"
                + "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"CIRURGIA\",\"percentual\":0}");
        assertEquals(200, r.getStatus(), r.getContentAsString());
    }

    private String novoProcedimento(Dentista d, String nome) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.POST, "/api/procedimentos", dono, "{\"pacienteId\":\"" + maria.getId()
                + "\",\"nomeProcedimento\":\"" + nome + "\",\"valor\":600,\"dataPrimeiroPagamento\":\"2026-12-10\","
                + "\"tipoPagamento\":\"PARCELADO\",\"numeroParcelas\":2" + (d == null ? "" : ",\"dentistaId\":\"" + d.getId() + "\"") + "}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        return json(r).get("id").asString();
    }

    private void editarNome(String procId, String nome) throws Exception {
        MockHttpServletResponse r = chamar(HttpMethod.PUT, "/api/procedimentos/" + procId, dono,
                "{\"pacienteId\":\"" + maria.getId() + "\",\"nomeProcedimento\":\"" + nome + "\",\"valor\":600}");
        assertEquals(200, r.getStatus(), r.getContentAsString());
    }

    /** O retrato no procedimento e em todas as contas dele. */
    private void retrato(String procId, Double percentual, OrigemPercentualEnum origem) {
        Procedimento p = mongoTemplate.findById(procId, Procedimento.class);
        assertEquals(percentual, p.getPercentualComissaoAplicado(), "percentual do procedimento");
        assertEquals(origem, p.getOrigemPercentualComissao(), "origem do procedimento");
        List<ContaReceber> contas = mongoTemplate.find(Query.query(Criteria.where("procedimentoId").is(procId)), ContaReceber.class);
        assertFalse(contas.isEmpty());
        contas.forEach(c -> {
            assertEquals(percentual, c.getPercentualComissaoAplicado(), "percentual da conta");
            assertEquals(origem, c.getOrigemPercentualComissao(), "origem da conta");
        });
    }

    private ContaReceber paga(Dentista d, Double percentual, OrigemPercentualEnum origem, String valor, int dia) {
        LocalDate data = LocalDate.of(2026, 11, dia);
        Recebimento r = Recebimento.builder().id(UUID.randomUUID().toString()).valor(Double.valueOf(valor)).valorLiquido(Double.valueOf(valor))
                .data(data).forma(FormaPagamentoEnum.PIX).origem(OrigemRecebimentoEnum.MANUAL).build();
        return mongoTemplate.save(ContaReceber.builder().clinicaId(pro.getId()).pacienteId(maria.getId()).descricao("Tratamento")
                .valorTotal(Double.valueOf(valor)).valorPago(Double.valueOf(valor)).formaPagamento(FormaPagamentoEnum.PIX)
                .status(StatusFinanceiroEnum.PAGO).dataVencimento(data).dataPagamento(data).dentistaId(d.getId())
                .percentualComissaoAplicado(percentual).origemPercentualComissao(origem).recebimentos(new ArrayList<>(List.of(r))).build());
    }

    private void campo(MockHttpServletResponse r, String campo, String mensagem) throws Exception {
        assertEquals(400, r.getStatus(), r.getContentAsString());
        assertEquals(mensagem, json(r).get("mensagem").get(campo).asString(), r.getContentAsString());
    }

    private static void reais(String esperado, JsonNode valor) {
        assertEquals(0, new BigDecimal(esperado).compareTo(valor.decimalValue()), "esperado " + esperado + ", veio " + valor);
    }

    private static String origemDo(JsonNode itens, String contaId) {
        for (JsonNode i : itens) {
            if (contaId.equals(i.get("contaReceberId").asString())) {
                return i.get("origemPercentual").isNull() ? null : i.get("origemPercentual").asString();
            }
        }
        throw new AssertionError("item ausente: " + contaId);
    }

    // ───────────── especialidade ─────────────

    @Test
    void especialidade_TodosOsProcedimentosMapeados_CatalogoEProcedimento() throws Exception {
        for (NomeProcedimentoEnum n : NomeProcedimentoEnum.values()) {
            assertNotNull(n.getEspecialidade(), n.name());
        }
        assertEquals(EspecialidadeEnum.ENDODONTIA, NomeProcedimentoEnum.TRATAMENTO_CANAL_MULTIRRADICULAR.getEspecialidade());
        assertEquals(EspecialidadeEnum.CLINICO_GERAL, NomeProcedimentoEnum.PROFILAXIA.getEspecialidade());
        JsonNode catalogo = json(get(COMISSOES + "/catalogo-procedimentos", financeiro));
        assertEquals(43, catalogo.get("procedimentos").size());
        JsonNode primeiro = catalogo.get("procedimentos").get(0);
        assertEquals("RESTAURACAO_RESINA", primeiro.get("nomeProcedimento").asString());
        assertEquals("Restauração em Resina", primeiro.get("nome").asString());
        assertEquals("CLINICO_GERAL", primeiro.get("especialidade").asString());
        assertEquals(10, catalogo.get("especialidades").size());

        String procId = novoProcedimento(null, "TRATAMENTO_CANAL_BIRRADICULAR");
        JsonNode proc = json(get("/api/procedimentos/" + procId, dono));
        assertEquals("ENDODONTIA", proc.get("especialidade").asString());
        MockHttpServletResponse forjada = chamar(HttpMethod.PUT, "/api/procedimentos/" + procId, dono, "{\"pacienteId\":\"" + maria.getId()
                + "\",\"nomeProcedimento\":\"PROFILAXIA\",\"valor\":600,\"especialidade\":\"ORTODONTIA\"}");
        assertEquals(200, forjada.getStatus(), forjada.getContentAsString());
        assertEquals("CLINICO_GERAL", json(forjada).get("especialidade").asString(), "o corpo não escolhe a especialidade");

        Procedimento semNome = mongoTemplate.save(Procedimento.builder().clinicaId(pro.getId()).pacienteId(maria.getId())
                .dentistaId(ana.getId()).build());
        JsonNode cp = json(get(COMISSOES + "/procedimentos/" + semNome.getId(), dono));
        assertTrue(cp.get("especialidade").isNull());
        assertEquals("PADRAO", cp.get("origemPercentual").asString());
        reais("40", cp.get("percentualPelaRegra"));
    }

    // ───────────── regras ─────────────

    @Test
    void regras_SoDoDono_ValidacaoOrdemESubstituicao() throws Exception {
        regrasDaAna();
        JsonNode lidas = json(get(COMISSOES + "/dentistas/" + ana.getId() + "/regras", financeiro));
        assertEquals("Ana Lima", lidas.get("nome").asString());
        assertEquals("PERCENTUAL", lidas.get("modeloRemuneracao").asString());
        reais("40", lidas.get("percentualComissaoPadrao"));
        JsonNode r = lidas.get("regras");
        assertEquals(3, r.size());
        assertEquals("ENDODONTIA", r.get(0).get("especialidade").asString(), "especialidades primeiro, na ordem do enum");
        assertEquals("CIRURGIA", r.get(1).get("especialidade").asString());
        assertEquals("RETRATAMENTO_CANAL", r.get(2).get("nomeProcedimento").asString());
        assertTrue(r.get(2).get("especialidade").isNull());
        assertEquals("PERCENTUAL", r.get(2).get("tipoCalculo").asString());
        reais("0", r.get(1).get("percentual"));

        JsonNode config = json(get(COMISSOES + "/configuracao", dono));
        for (JsonNode d : config.get("dentistas")) {
            assertEquals(d.get("dentistaId").asString().equals(ana.getId()) ? 3 : 0, d.get("regras").size());
        }

        String esp = "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ENDODONTIA\",\"percentual\":30}";
        campo(regras(ana, dono, esp + ",{\"escopo\":\"OUTRO\",\"percentual\":1}"), "regras[1].escopo",
                "Tipo de regra inválido. Informe Especialidade ou Procedimento.");
        campo(regras(ana, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"NADA\",\"percentual\":1}"), "regras[0].especialidade",
                "Selecione a especialidade da regra.");
        campo(regras(ana, dono, "{\"escopo\":\"PROCEDIMENTO\",\"especialidade\":\"ENDODONTIA\",\"percentual\":1}"), "regras[0].nomeProcedimento",
                "Selecione o procedimento da regra.");
        campo(regras(ana, dono, "{\"escopo\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"PROFILAXIA\",\"tipoCalculo\":\"OUTRO\",\"percentual\":1}"),
                "regras[0].tipoCalculo", "Tipo de cálculo inválido. Informe Percentual ou Valor fixo.");
        String msgPct = "Informe um percentual de 0 a 100, com até 2 casas decimais.";
        campo(regras(ana, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ESTETICA\",\"percentual\":100.01}"), "regras[0].percentual", msgPct);
        campo(regras(ana, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ESTETICA\",\"percentual\":-1}"), "regras[0].percentual", msgPct);
        campo(regras(ana, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ESTETICA\",\"percentual\":2.555}"), "regras[0].percentual", msgPct);
        campo(regras(ana, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ESTETICA\"}"), "regras[0].percentual", msgPct);
        campo(regras(ana, dono, esp + "," + esp), "regras[1].especialidade", "Já existe uma regra para esta especialidade.");
        String proc = "{\"escopo\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"PROFILAXIA\",\"percentual\":10}";
        campo(regras(ana, dono, proc + "," + esp + "," + proc), "regras[2].nomeProcedimento", "Já existe uma regra para este procedimento.");
        assertEquals(3, mongoTemplate.findById(ana.getId(), Dentista.class).getRegrasComissao().size(), "erro não grava nada");

        MockHttpServletResponse negado = regras(ana, financeiro, esp);
        assertEquals(403, negado.getStatus());
        assertEquals("Somente o proprietário ou um sócio pode alterar as comissões.", json(negado).get("mensagem").asString());
        assertEquals(404, get(COMISSOES + "/dentistas/" + dentista(clinica(), "De fora", 10.0).getId() + "/regras", dono).getStatus());

        // O campo de fora do escopo volta nulo; tipo ausente vira PERCENTUAL; a lista substitui a anterior
        JsonNode trocadas = json(regras(ana, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ESTETICA\",\"nomeProcedimento\":\"PROFILAXIA\",\"percentual\":12.5}"));
        assertEquals(1, trocadas.get("regras").size());
        assertTrue(trocadas.get("regras").get(0).get("nomeProcedimento").isNull());
        assertEquals("PERCENTUAL", trocadas.get("regras").get(0).get("tipoCalculo").asString());

        // O cadastro do dentista não mostra nem apaga as regras
        String cadastro = get("/api/dentistas/" + ana.getId(), dono).getContentAsString();
        assertFalse(cadastro.contains("regras"), cadastro);
        assertEquals(200, chamar(HttpMethod.PUT, "/api/dentistas/" + ana.getId(), dono,
                "{\"nomeCompleto\":\"Ana Lima\",\"cro\":\"CRO-SP 12345\",\"sexo\":\"FEMININO\",\"regrasComissao\":[]}").getStatus());
        assertEquals(1, mongoTemplate.findById(ana.getId(), Dentista.class).getRegrasComissao().size());

        assertEquals(0, json(regras(ana, dono, "")).get("regras").size(), "lista vazia apaga");
    }

    // ───────────── prioridade e retrato ─────────────

    @Test
    void prioridade_RetratoNoProcedimentoENasContas_ManualProcedimentoEspecialidadePadrao() throws Exception {
        regrasDaAna();
        String canal = novoProcedimento(ana, "TRATAMENTO_CANAL_UNIRRADICULAR");
        retrato(canal, 30.0, OrigemPercentualEnum.ESPECIALIDADE);
        String retratamento = novoProcedimento(ana, "RETRATAMENTO_CANAL");
        retrato(retratamento, 50.0, OrigemPercentualEnum.PROCEDIMENTO);
        String extracao = novoProcedimento(ana, "EXTRACAO_SIMPLES");
        retrato(extracao, 0.0, OrigemPercentualEnum.ESPECIALIDADE);
        String resina = novoProcedimento(ana, "RESTAURACAO_RESINA");
        retrato(resina, 40.0, OrigemPercentualEnum.PADRAO);

        // Mudar as regras depois não reescreve o retrato
        assertEquals(200, regras(ana, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ENDODONTIA\",\"percentual\":35},"
                + "{\"escopo\":\"PROCEDIMENTO\",\"nomeProcedimento\":\"RETRATAMENTO_CANAL\",\"percentual\":50}").getStatus());
        retrato(canal, 30.0, OrigemPercentualEnum.ESPECIALIDADE);

        // Trocar o nome refaz pela regra do novo procedimento
        editarNome(canal, "RETRATAMENTO_CANAL");
        retrato(canal, 50.0, OrigemPercentualEnum.PROCEDIMENTO);
        editarNome(canal, "PROFILAXIA");
        retrato(canal, 40.0, OrigemPercentualEnum.PADRAO);

        // Ajuste manual vence tudo e sobrevive à troca de nome; sem ele, volta a regra
        JsonNode manual = json(chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + canal, dono, "{\"percentualComissaoAplicado\":45}"));
        assertEquals("MANUAL", manual.get("origemPercentual").asString());
        reais("40", manual.get("percentualPelaRegra"));
        assertEquals("CLINICO_GERAL", manual.get("especialidade").asString());
        retrato(canal, 45.0, OrigemPercentualEnum.MANUAL);
        editarNome(canal, "TRATAMENTO_CANAL_BIRRADICULAR");
        retrato(canal, 45.0, OrigemPercentualEnum.MANUAL);
        JsonNode semAjuste = json(chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + canal, dono, "{\"percentualComissaoAplicado\":null}"));
        assertEquals("ESPECIALIDADE", semAjuste.get("origemPercentual").asString());
        reais("35", semAjuste.get("percentualComissaoAplicado"));
        retrato(canal, 35.0, OrigemPercentualEnum.ESPECIALIDADE);
        // Sem regra que se aplique, o ajuste removido volta ao padrão atual (sem retrato), como antes das regras
        chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + resina, dono, "{\"percentualComissaoAplicado\":45}");
        JsonNode padrao = json(chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + resina, dono, "{\"percentualComissaoAplicado\":null}"));
        assertEquals("PADRAO", padrao.get("origemPercentual").asString());
        retrato(resina, null, null);

        // Conta a receber: com procedimento segue a regra dele; avulsa, o padrão; trocar o dentista refaz
        Procedimento cirurgia = mongoTemplate.save(Procedimento.builder().clinicaId(pro.getId()).pacienteId(maria.getId())
                .nomeProcedimento(NomeProcedimentoEnum.EXTRACAO_DENTE_SISO).build());
        String base = "{\"pacienteId\":\"" + maria.getId() + "\",\"descricao\":\"Conta\",\"valorTotal\":100,\"formaPagamento\":\"PIX\","
                + "\"dataVencimento\":\"2026-12-20\",\"status\":\"PENDENTE\"";
        assertEquals(200, regras(ana, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"CIRURGIA\",\"percentual\":0}").getStatus());
        JsonNode daCirurgia = json(chamar(HttpMethod.POST, "/api/contas-receber", dono, base + ",\"procedimentoId\":\"" + cirurgia.getId()
                + "\",\"dentistaId\":\"" + ana.getId() + "\",\"origemPercentualComissao\":\"MANUAL\"}"));
        reais("0", daCirurgia.get("percentualComissaoAplicado"));
        assertEquals("ESPECIALIDADE", daCirurgia.get("origemPercentualComissao").asString(), "o corpo não escolhe a origem");
        JsonNode avulsa = json(chamar(HttpMethod.POST, "/api/contas-receber", dono, base + ",\"dentistaId\":\"" + ana.getId() + "\"}"));
        reais("40", avulsa.get("percentualComissaoAplicado"));
        assertEquals("PADRAO", avulsa.get("origemPercentualComissao").asString());
        JsonNode trocada = json(chamar(HttpMethod.PUT, "/api/contas-receber/" + daCirurgia.get("id").asString(), dono,
                base + ",\"procedimentoId\":\"" + cirurgia.getId() + "\",\"dentistaId\":\"" + bruno.getId() + "\"}"));
        assertTrue(trocada.get("percentualComissaoAplicado").isNull());
        assertEquals("PADRAO", trocada.get("origemPercentualComissao").asString());
        JsonNode devolvida = json(chamar(HttpMethod.PUT, "/api/contas-receber/" + daCirurgia.get("id").asString(), dono,
                base + ",\"procedimentoId\":\"" + cirurgia.getId() + "\",\"dentistaId\":\"" + ana.getId() + "\"}"));
        reais("0", devolvida.get("percentualComissaoAplicado"));
        assertEquals("ESPECIALIDADE", devolvida.get("origemPercentualComissao").asString());
    }

    @Test
    void dentistaSemRegras_ComportaSeComoAntes() throws Exception {
        String resina = novoProcedimento(ana, "RESTAURACAO_RESINA");
        retrato(resina, 40.0, OrigemPercentualEnum.PADRAO);
        chamar(HttpMethod.PUT, COMISSOES + "/dentistas/" + ana.getId(), dono, "{\"percentualComissaoPadrao\":20}");
        editarNome(resina, "TRATAMENTO_CANAL_UNIRRADICULAR");
        retrato(resina, 40.0, OrigemPercentualEnum.PADRAO);
        // Retrato antigo (sem origem) com regras novas: trocar o nome não mexe, pode ter sido ajuste manual
        regrasDaAna();
        mongoTemplate.updateMulti(Query.query(Criteria.where("procedimentoId").is(resina)),
                new Update().unset("origemPercentualComissao"), ContaReceber.class);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(resina)),
                new Update().unset("origemPercentualComissao"), Procedimento.class);
        editarNome(resina, "RETRATAMENTO_CANAL");
        retrato(resina, 40.0, null);
        JsonNode cp = json(get(COMISSOES + "/procedimentos/" + resina, dono));
        assertTrue(cp.get("origemPercentual").isNull(), "origem desconhecida");
        reais("50", cp.get("percentualPelaRegra"));
    }

    @Test
    void semAjusteESemRegra_TrocarONomeRecalculaPelaRegraNova() throws Exception {
        regrasDaAna();
        String resina = novoProcedimento(ana, "RESTAURACAO_RESINA");
        chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + resina, dono, "{\"percentualComissaoAplicado\":45}");
        chamar(HttpMethod.PUT, COMISSOES + "/procedimentos/" + resina, dono, "{\"percentualComissaoAplicado\":null}");
        retrato(resina, null, null);
        editarNome(resina, "TRATAMENTO_CANAL_MULTIRRADICULAR");
        retrato(resina, 30.0, OrigemPercentualEnum.ESPECIALIDADE);
    }

    @Test
    void contaSemDentista_VincularProcedimentoEDentistaNoMesmoPut_UsaARegraDoProcedimentoNovo() throws Exception {
        regrasDaAna();
        Procedimento retratamento = mongoTemplate.save(Procedimento.builder().clinicaId(pro.getId()).pacienteId(maria.getId())
                .nomeProcedimento(NomeProcedimentoEnum.RETRATAMENTO_CANAL).build());
        String base = "{\"pacienteId\":\"" + maria.getId() + "\",\"descricao\":\"Conta\",\"valorTotal\":100,\"formaPagamento\":\"PIX\","
                + "\"dataVencimento\":\"2026-12-20\",\"status\":\"PENDENTE\"";
        JsonNode avulsa = json(chamar(HttpMethod.POST, "/api/contas-receber", dono, base + "}"));
        assertTrue(avulsa.get("dentistaId").isNull());
        JsonNode vinculada = json(chamar(HttpMethod.PUT, "/api/contas-receber/" + avulsa.get("id").asString(), dono,
                base + ",\"procedimentoId\":\"" + retratamento.getId() + "\",\"dentistaId\":\"" + ana.getId() + "\"}"));
        assertEquals(retratamento.getId(), vinculada.get("procedimentoId").asString());
        reais("50", vinculada.get("percentualComissaoAplicado"));
        assertEquals("PROCEDIMENTO", vinculada.get("origemPercentualComissao").asString());
    }

    // ───────────── apuração e fechamento ─────────────

    @Test
    void apuracaoEFechamento_MostramAOrigem_ZeroDeRegraNaoEAviso() throws Exception {
        regrasDaAna();
        ContaReceber esp = paga(ana, 30.0, OrigemPercentualEnum.ESPECIALIDADE, "100", 3);
        ContaReceber proc = paga(ana, 50.0, OrigemPercentualEnum.PROCEDIMENTO, "100", 4);
        ContaReceber manual = paga(ana, 45.0, OrigemPercentualEnum.MANUAL, "100", 5);
        ContaReceber semRetrato = paga(ana, null, null, "100", 6);
        ContaReceber antiga = paga(ana, 25.0, null, "100", 7);
        ContaReceber zero = paga(ana, 0.0, OrigemPercentualEnum.ESPECIALIDADE, "100", 8);

        JsonNode apurado = json(get(COMISSOES + "?de=2026-11-01&ate=2026-11-30&dentistaId=" + ana.getId(), dono));
        JsonNode linha = apurado.get("dentistas").get(0);
        assertEquals(0, linha.get("semPercentual").asLong(), "zero de regra não é falta de percentual");
        reais("190", linha.get("comissaoGerada"));
        JsonNode itens = apurado.get("itens");
        assertEquals(5, itens.size(), "o item de zero não entra no fechamento");
        assertEquals("ESPECIALIDADE", origemDo(itens, esp.getId()));
        assertEquals("PROCEDIMENTO", origemDo(itens, proc.getId()));
        assertEquals("MANUAL", origemDo(itens, manual.getId()));
        assertEquals("PADRAO", origemDo(itens, semRetrato.getId()));
        assertNull(origemDo(itens, antiga.getId()), "retrato anterior às regras");

        // Zero manual continua sendo aviso, como antes
        paga(ana, 0.0, OrigemPercentualEnum.MANUAL, "100", 9);
        assertEquals(1, json(get(COMISSOES + "?de=2026-11-01&ate=2026-11-30", dono)).get("dentistas").get(0).get("semPercentual").asLong());

        MockHttpServletResponse r = chamar(HttpMethod.POST, COMISSOES + "/fechamentos", dono,
                "{\"dentistaId\":\"" + ana.getId() + "\",\"de\":\"2026-11-01\",\"ate\":\"2026-11-30\"}");
        assertEquals(201, r.getStatus(), r.getContentAsString());
        JsonNode fechado = json(r);
        reais("190", fechado.get("valorFinal"));
        JsonNode lido = json(get(COMISSOES + "/fechamentos/" + fechado.get("id").asString(), dono));
        assertEquals("PROCEDIMENTO", origemDo(lido.get("itens"), proc.getId()));
        assertEquals("PADRAO", origemDo(lido.get("itens"), semRetrato.getId()));
        assertNull(origemDo(lido.get("itens"), antiga.getId()));

        // Dentista em DIARIA guarda as regras, mas elas não geram comissão
        assertEquals(200, chamar(HttpMethod.PUT, COMISSOES + "/dentistas/" + bruno.getId() + "/remuneracao", dono,
                "{\"modeloRemuneracao\":\"DIARIA\",\"valorDiaria\":300}").getStatus());
        assertEquals(200, regras(bruno, dono, "{\"escopo\":\"ESPECIALIDADE\",\"especialidade\":\"ENDODONTIA\",\"percentual\":30}").getStatus());
        paga(bruno, 30.0, OrigemPercentualEnum.ESPECIALIDADE, "100", 10);
        JsonNode doBruno = json(get(COMISSOES + "?de=2026-11-01&ate=2026-11-30&dentistaId=" + bruno.getId(), dono)).get("dentistas").get(0);
        reais("0", doBruno.get("comissaoGerada"));
        assertEquals(1, json(get(COMISSOES + "/dentistas/" + bruno.getId() + "/regras", dono)).get("regras").size());
    }

    @Test
    void isolamentoEPlano() throws Exception {
        Clinica outra = clinica();
        ativa(outra, PlanoEnum.PRO, CicloAssinaturaEnum.MENSAL, "sub_" + outra.getId(), HOJE.plusDays(10));
        User donoDeFora = usuario(outra, RoleEnum.PROPRIETARIO);
        assertEquals(404, regras(ana, donoDeFora, "").getStatus());
        assertEquals(404, get(COMISSOES + "/dentistas/" + ana.getId() + "/regras", donoDeFora).getStatus());
        Clinica start = clinica();
        ativa(start, PlanoEnum.START, CicloAssinaturaEnum.MENSAL, "sub_" + start.getId(), HOJE.plusDays(10));
        assertEquals(403, get(COMISSOES + "/catalogo-procedimentos", usuario(start, RoleEnum.PROPRIETARIO)).getStatus());
        assertNull(mongoTemplate.findById(ana.getId(), Dentista.class).getRegrasComissao());
    }
}
