package com.example.demo.service;

import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.ContaPagar;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Dentista;
import com.example.demo.model.Estoque;
import com.example.demo.model.Paciente;
import com.example.demo.model.Orcamento;
import com.example.demo.model.Procedimento;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.FusoGravacao;
import com.example.demo.util.JanelaProdutividade.Granularidade;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.example.demo.service.AgregacaoDiariaService.centavos;
import static com.example.demo.service.AgregacaoDiariaService.formato;
import static com.example.demo.service.AgregacaoDiariaService.paraData;
import static com.example.demo.service.AgregacaoDiariaService.paraTexto;
import static com.example.demo.service.AgregacaoDiariaService.seNulo;

/**
 * Agregações dos relatórios fora da regra do caixa (que fica em {@link AgregacaoDiariaService}): contas a pagar, saldos em
 * aberto, atraso e agenda por dentista. Toda consulta começa por clinicaId; dinheiro em centavos inteiros, item a item.
 */
@Service
public class AgregacaoRelatorioService {

    private static final String TOTAL = "total";
    private static final List<String> EM_ABERTO = List.of(StatusFinanceiroEnum.PENDENTE.name(), StatusFinanceiroEnum.ATRASADO.name());
    private static final List<String> NAO_CANCELADAS = List.of(StatusFinanceiroEnum.PENDENTE.name(),
            StatusFinanceiroEnum.ATRASADO.name(), StatusFinanceiroEnum.PAGO.name());

    /** Saldo em atraso de uma faixa: valor, títulos e pacientes distintos. */
    public record Atraso(BigDecimal valor, long titulos, Set<Object> pacientes) {}

    /** Um título em atraso, sem descrição (pode citar o procedimento). */
    public record TituloAberto(String contaId, String pacienteId, Integer parcelaAtual, Integer numeroParcelas,
                               LocalDate dataVencimento, BigDecimal valorTotal, BigDecimal valorPago, BigDecimal saldo) {}

    /** Agendamentos de um dentista num status; {@code passado} = começou antes de "agora". Pacientes só dos realizados. */
    public record AgendaDentista(String dentistaId, StatusAgendamentoEnum status, boolean passado, long total, Set<Object> pacientes) {}

    /** Nome e situação do cadastro do dentista. */
    public record CadastroDentista(String id, String nome, boolean ativo) {}

    /**
     * Procedimentos de um tipo e status cadastrados no período: quantidade, valor e concluídos sem dataRealizacao.
     * {@code aprovados} e {@code valorAprovado} são a parte que veio de um orçamento aprovado.
     */
    public record Orcados(NomeProcedimentoEnum procedimento, StatusProcedimentoEnum status, long quantidade, BigDecimal valor,
                          long concluidosSemData, long aprovados, BigDecimal valorAprovado) {}

    /** Procedimentos CONCLUIDO de um tipo com dataRealizacao no período. */
    public record Concluidos(NomeProcedimentoEnum procedimento, long quantidade, BigDecimal valor) {}

    /** Agendamentos REALIZADO com paciente no período: pacientes distintos, consultas e pacientes com 2 ou mais. */
    public record Atendimentos(long pacientes, long consultas, long comRetorno) {}

    /** Paciente sem consulta realizada desde o limite: dia da última e total de realizadas. */
    public record Inativo(String pacienteId, LocalDate ultimaConsulta, long consultas) {}

    public record Inativos(List<Inativo> itens, long total) {}

    /** Paciente cadastrado no período, com o "Como conheceu" gravado (nome do enum ou {@code null}). */
    public record NovoPaciente(String id, String canal) {}

    private static final List<String> NA_AGENDA = List.of(StatusAgendamentoEnum.AGENDADO.name(),
            StatusAgendamentoEnum.CONFIRMADO.name(), StatusAgendamentoEnum.EM_ATENDIMENTO.name());

    private final MongoTemplate mongoTemplate;

    public AgregacaoRelatorioService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** Contas a pagar PAGO por bucket de dataPagamento e categoria (sem categoria ou desconhecida: OUTRO). */
    public Map<String, Map<CategoriaContaPagarEnum, BigDecimal>> somarPagas(String clinicaId, LocalDate de, LocalDate ate,
                                                                          Granularidade granularidade) {
        List<Document> pipeline = List.of(
                new Document("$match", new Document("clinicaId", clinicaId).append("status", StatusFinanceiroEnum.PAGO.name())
                        .append("dataPagamento", periodo(de, ate))),
                new Document("$group", new Document("_id", new Document("b", bucket("dataPagamento", granularidade))
                        .append("c", "$categoria")).append("centavos", new Document("$sum", centavos("$valor")))));
        Map<String, Map<CategoriaContaPagarEnum, BigDecimal>> porBucket = new TreeMap<>();
        for (Document linha : executar(ContaPagar.class, pipeline)) {
            Document id = linha.get("_id", Document.class);
            porBucket.computeIfAbsent(id.getString("b"), b -> new EnumMap<>(CategoriaContaPagarEnum.class))
                    .merge(categoria(id.getString("c")), reais(linha.get("centavos")), BigDecimal::add);
        }
        return porBucket;
    }

    /** Valor das contas a pagar em aberto, por bucket de vencimento. */
    public Map<String, BigDecimal> somarAPagar(String clinicaId, LocalDate de, LocalDate ate, Granularidade granularidade) {
        return somarPorBucket(ContaPagar.class, new Document("clinicaId", clinicaId).append("status", new Document("$in", EM_ABERTO))
                .append("dataVencimento", periodo(de, ate)), "dataVencimento", granularidade, centavos("$valor"));
    }

    /** Saldo (valor total - valor pago, nunca negativo) das contas a receber em aberto, por bucket de vencimento. */
    public Map<String, BigDecimal> somarAReceber(String clinicaId, LocalDate de, LocalDate ate, Granularidade granularidade) {
        return somarPorBucket(ContaReceber.class, new Document("clinicaId", clinicaId).append("status", new Document("$in", EM_ABERTO))
                .append("dataVencimento", periodo(de, ate)), "dataVencimento", granularidade, saldo());
    }

    /**
     * Saldo em atraso por faixa de dias ({@code ATE_30}, {@code 31_60}, {@code 61_90}, {@code MAIS_90}, contados até
     * {@code hoje}), das contas em aberto com vencimento antes de {@code venceAntesDe}. Faixa sem título não aparece.
     */
    public Map<String, Atraso> emAtrasoPorFaixa(String clinicaId, LocalDate venceAntesDe, LocalDate hoje) {
        Document faixa = new Document("$switch", new Document("branches", List.of(
                ramo(hoje.minusDays(30), "ATE_30"), ramo(hoje.minusDays(60), "31_60"), ramo(hoje.minusDays(90), "61_90")))
                .append("default", "MAIS_90"));
        List<Document> pipeline = List.of(
                new Document("$match", emAberto(clinicaId, null, venceAntesDe)),
                new Document("$project", new Document("pacienteId", 1).append("faixa", faixa).append("saldo", saldo())),
                new Document("$match", new Document("saldo", new Document("$gt", 0))),
                new Document("$group", new Document("_id", "$faixa").append("centavos", new Document("$sum", "$saldo"))
                        .append("titulos", new Document("$sum", 1)).append("pacientes", new Document("$addToSet", "$pacienteId"))));
        Map<String, Atraso> porFaixa = new HashMap<>();
        for (Document linha : executar(ContaReceber.class, pipeline)) {
            porFaixa.put(linha.getString("_id"), new Atraso(reais(linha.get("centavos")), ((Number) linha.get("titulos")).longValue(),
                    new HashSet<>(linha.getList("pacientes", Object.class))));
        }
        return porFaixa;
    }

    /** Uma página dos títulos em aberto com saldo e vencimento em [{@code venceDe}, {@code venceAntesDe}), do mais antigo. */
    public List<TituloAberto> titulosEmAtraso(String clinicaId, LocalDate venceDe, LocalDate venceAntesDe, long pular, int limite) {
        List<Document> pipeline = List.of(
                new Document("$match", emAberto(clinicaId, venceDe, venceAntesDe)),
                new Document("$project", new Document("pacienteId", 1).append("parcelaAtual", 1).append("numeroParcelas", 1)
                        .append("dataVencimento", 1).append("total", centavos("$valorTotal")).append("pago", centavos("$valorPago"))
                        .append("saldo", saldo())),
                new Document("$match", new Document("saldo", new Document("$gt", 0))),
                new Document("$sort", new Document("dataVencimento", 1).append("_id", 1)),
                new Document("$skip", pular),
                new Document("$limit", limite));
        List<TituloAberto> titulos = new ArrayList<>();
        for (Document linha : executar(ContaReceber.class, pipeline)) {
            Object id = linha.get("_id");
            titulos.add(new TituloAberto(id == null ? null : id.toString(), linha.getString("pacienteId"),
                    inteiro(linha.get("parcelaAtual")), inteiro(linha.get("numeroParcelas")),
                    linha.get("dataVencimento", Date.class).toInstant().atZone(FusoGravacao.zona()).toLocalDate(),
                    reais(linha.get("total")), reais(linha.get("pago")), reais(linha.get("saldo"))));
        }
        return titulos;
    }

    /** Valor total das contas não canceladas (pagas ou não) com vencimento antes de {@code venceAntesDe} (base da taxa de inadimplência). */
    public BigDecimal valorVencido(String clinicaId, LocalDate venceAntesDe) {
        List<Document> pipeline = List.of(
                new Document("$match", new Document("clinicaId", clinicaId).append("status", new Document("$in", NAO_CANCELADAS))
                        .append("dataVencimento", new Document("$lt", paraData(venceAntesDe))).append("convenioId", null)),
                new Document("$group", new Document("_id", null).append("centavos", new Document("$sum", centavos("$valorTotal")))));
        for (Document linha : executar(ContaReceber.class, pipeline)) {
            return reais(linha.get("centavos"));
        }
        return BigDecimal.ZERO.setScale(2);
    }

    /**
     * Agendamentos com início entre {@code de} e {@code ate} (inclusivos), por dentista, status e se já começaram antes de
     * {@code agora} (horário de parede de São Paulo). {@code dentistaId} opcional.
     */
    public List<AgendaDentista> contarAgendaPorDentista(String clinicaId, LocalDate de, LocalDate ate, LocalDateTime agora,
                                                        String dentistaId) {
        Document filtro = new Document("clinicaId", clinicaId).append("dataHoraInicio", periodo(de, ate));
        if (dentistaId != null) {
            filtro.append("dentistaId", dentistaId);
        }
        Document realizado = new Document("$eq", Arrays.asList("$status", StatusAgendamentoEnum.REALIZADO.name()));
        List<Document> pipeline = List.of(
                new Document("$match", filtro),
                new Document("$group", new Document("_id", new Document("d", "$dentistaId").append("s", "$status")
                        .append("p", new Document("$lt", Arrays.asList("$dataHoraInicio", paraData(agora)))))
                        .append("total", new Document("$sum", 1))
                        .append("pacientes", new Document("$addToSet",
                                new Document("$cond", Arrays.asList(realizado, "$pacienteId", "$$REMOVE"))))));
        List<AgendaDentista> linhas = new ArrayList<>();
        for (Document linha : executar(Agendamento.class, pipeline)) {
            Document id = linha.get("_id", Document.class);
            StatusAgendamentoEnum status = status(id.getString("s"));
            if (status != null) {
                linhas.add(new AgendaDentista(id.getString("d"), status, Boolean.TRUE.equals(id.getBoolean("p")),
                        ((Number) linha.get("total")).longValue(), new HashSet<>(linha.getList("pacientes", Object.class))));
            }
        }
        return linhas;
    }

    /** Nome e situação de todos os dentistas da clínica (sem CPF nem contato). */
    public Map<String, CadastroDentista> dentistas(String clinicaId) {
        Query consulta = new Query(Criteria.where("clinicaId").is(clinicaId));
        consulta.fields().include("nomeCompleto", "ativo");
        Map<String, CadastroDentista> porId = new HashMap<>();
        for (Dentista d : mongoTemplate.find(consulta, Dentista.class)) {
            porId.put(d.getId(), new CadastroDentista(d.getId(), d.getNomeCompleto(), Boolean.TRUE.equals(d.getAtivo())));
        }
        return porId;
    }

    /** Só o nome completo dos pacientes pedidos, da própria clínica. */
    public Map<String, String> nomesPacientes(String clinicaId, Collection<String> ids) {
        List<Object> chaves = new ArrayList<>();
        for (String id : ids) {
            if (id != null) {
                chaves.add(ObjectId.isValid(id) ? new ObjectId(id) : id);
            }
        }
        if (chaves.isEmpty()) {
            return Map.of();
        }
        Query consulta = new Query(Criteria.where("clinicaId").is(clinicaId).and("_id").in(chaves));
        consulta.fields().include("nomeCompleto");
        Map<String, String> nomes = new HashMap<>();
        for (Paciente p : mongoTemplate.find(consulta, Paciente.class)) {
            nomes.put(p.getId(), p.getNomeCompleto());
        }
        return nomes;
    }

    private Map<String, BigDecimal> somarPorBucket(Class<?> tipo, Document filtro, String campoData, Granularidade granularidade,
                                                   Document valor) {
        List<Document> pipeline = List.of(
                new Document("$match", filtro),
                new Document("$group", new Document("_id", bucket(campoData, granularidade)).append("centavos", new Document("$sum", valor))));
        Map<String, BigDecimal> porBucket = new TreeMap<>();
        for (Document linha : executar(tipo, pipeline)) {
            porBucket.put(linha.getString("_id"), reais(linha.get("centavos")));
        }
        return porBucket;
    }

    private static Document emAberto(String clinicaId, LocalDate venceDe, LocalDate venceAntesDe) {
        Document vencimento = new Document("$lt", paraData(venceAntesDe));
        if (venceDe != null) {
            vencimento.append("$gte", paraData(venceDe));
        }
        // Conta de convênio é dívida da operadora, não do paciente: fica fora da inadimplência
        return new Document("clinicaId", clinicaId).append("status", new Document("$in", EM_ABERTO)).append("dataVencimento", vencimento)
                .append("convenioId", null);
    }

    private static Document ramo(LocalDate aPartirDe, String faixa) {
        return new Document("case", new Document("$gte", Arrays.asList("$dataVencimento", paraData(aPartirDe)))).append("then", faixa);
    }

    /** Valor total menos o pago, em centavos, nunca negativo. */
    private static Document saldo() {
        return new Document("$max", List.of(0, new Document("$subtract", List.of(centavos("$valorTotal"), centavos("$valorPago")))));
    }

    private static Object bucket(String campo, Granularidade granularidade) {
        return granularidade == null ? new Document("$literal", TOTAL) : paraTexto(campo, FusoGravacao.idMongo(), formato(granularidade));
    }

    private static Document periodo(LocalDate de, LocalDate ate) {
        return new Document("$gte", paraData(de)).append("$lt", paraData(ate.plusDays(1)));
    }

    private static CategoriaContaPagarEnum categoria(String nome) {
        try {
            return nome == null ? CategoriaContaPagarEnum.OUTRO : CategoriaContaPagarEnum.valueOf(nome);
        } catch (IllegalArgumentException e) {
            return CategoriaContaPagarEnum.OUTRO;
        }
    }

    private static StatusAgendamentoEnum status(String nome) {
        try {
            return nome == null ? null : StatusAgendamentoEnum.valueOf(nome);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ───────────── Fase 2 ─────────────

    /** Procedimentos cadastrados no período (createdAt é instante: dia de São Paulo), por tipo e status atual. */
    public List<Orcados> procedimentosOrcados(String clinicaId, LocalDate de, LocalDate ate) {
        Document aprovado = new Document("$ne", Arrays.asList(seNulo("$aprovadoEm", null), null));
        Document concluidoSemData = new Document("$and", List.of(
                new Document("$eq", Arrays.asList("$status", StatusProcedimentoEnum.CONCLUIDO.name())),
                new Document("$eq", Arrays.asList(seNulo("$dataRealizacao", null), null))));
        List<Document> pipeline = List.of(
                new Document("$match", new Document("clinicaId", clinicaId).append("createdAt", instantes(de, ate))),
                new Document("$group", new Document("_id", new Document("n", "$nomeProcedimento").append("s", "$status"))
                        .append("quantidade", new Document("$sum", 1))
                        .append("centavos", new Document("$sum", centavos("$valor")))
                        .append("semData", new Document("$sum", new Document("$cond", Arrays.asList(concluidoSemData, 1, 0))))
                        .append("aprovados", new Document("$sum", new Document("$cond", Arrays.asList(aprovado, 1, 0))))
                        .append("centavosAprovados", new Document("$sum",
                                new Document("$cond", Arrays.asList(aprovado, centavos("$valor"), 0))))));
        List<Orcados> linhas = new ArrayList<>();
        for (Document linha : executar(Procedimento.class, pipeline)) {
            Document id = linha.get("_id", Document.class);
            StatusProcedimentoEnum status = enumOuNulo(StatusProcedimentoEnum.class, id.getString("s"));
            // Sem status (ou com um que não existe mais): ainda não virou tratamento
            linhas.add(new Orcados(enumOuNulo(NomeProcedimentoEnum.class, id.getString("n")),
                    status == null ? StatusProcedimentoEnum.ORCADO : status, ((Number) linha.get("quantidade")).longValue(),
                    reais(linha.get("centavos")), ((Number) linha.get("semData")).longValue(),
                    ((Number) linha.get("aprovados")).longValue(), reais(linha.get("centavosAprovados"))));
        }
        return linhas;
    }

    /**
     * Itens que foram orçados ao paciente e não viraram procedimento, pela data de envio (conversão). Fora: rascunhos,
     * orçamentos com sucessor enviado (a versão ou cópia é que conta), itens aprovados e itens que vieram de um
     * procedimento "Orçado", que já contam como procedimento.
     */
    public List<Orcados> itensNaoAprovados(String clinicaId, LocalDate de, LocalDate ate) {
        // Durante a aprovação, o item que está virando procedimento ainda não foi marcado
        Document emAprovacao = new Document("$and", List.of(
                new Document("$eq", List.of("$status", StatusOrcamentoEnum.APROVANDO.name())),
                new Document("$in", List.of(new Document("$toString", "$itens._id"),
                        seNulo("$aprovacao.itens.itemId", List.of())))));
        List<Document> pipeline = List.of(
                new Document("$match", new Document("clinicaId", clinicaId).append("enviadoEm", instantes(de, ate))
                        .append("status", new Document("$ne", StatusOrcamentoEnum.RASCUNHO.name())).append("sucessorId", null)),
                new Document("$unwind", "$itens"),
                new Document("$match", new Document("itens.aprovado", new Document("$ne", true))
                        .append("itens.procedimentoOrigemId", null)
                        .append("$expr", new Document("$not", List.of(emAprovacao)))),
                new Document("$group", new Document("_id", "$itens.nomeProcedimento")
                        .append("quantidade", new Document("$sum", 1))
                        .append("centavos", new Document("$sum", "$itens.liquidoCentavos"))));
        List<Orcados> linhas = new ArrayList<>();
        for (Document linha : executar(Orcamento.class, pipeline)) {
            linhas.add(new Orcados(enumOuNulo(NomeProcedimentoEnum.class, linha.getString("_id")), StatusProcedimentoEnum.ORCADO,
                    ((Number) linha.get("quantidade")).longValue(), reais(linha.get("centavos")), 0, 0, reais(0)));
        }
        return linhas;
    }

    /** Procedimentos CONCLUIDO com dataRealizacao no período, cadastrados em qualquer data, por tipo. */
    public List<Concluidos> procedimentosConcluidos(String clinicaId, LocalDate de, LocalDate ate) {
        List<Document> pipeline = List.of(
                new Document("$match", new Document("clinicaId", clinicaId).append("status", StatusProcedimentoEnum.CONCLUIDO.name())
                        .append("dataRealizacao", periodo(de, ate))),
                new Document("$group", new Document("_id", "$nomeProcedimento")
                        .append("quantidade", new Document("$sum", 1))
                        .append("centavos", new Document("$sum", centavos("$valor")))));
        List<Concluidos> linhas = new ArrayList<>();
        for (Document linha : executar(Procedimento.class, pipeline)) {
            linhas.add(new Concluidos(enumOuNulo(NomeProcedimentoEnum.class, linha.getString("_id")),
                    ((Number) linha.get("quantidade")).longValue(), reais(linha.get("centavos"))));
        }
        return linhas;
    }

    /** Consultas realizadas no período (dataHoraInicio é horário de parede), só as que têm paciente. */
    public Atendimentos atendimentos(String clinicaId, LocalDate de, LocalDate ate) {
        List<Document> pipeline = List.of(
                new Document("$match", new Document("clinicaId", clinicaId).append("status", StatusAgendamentoEnum.REALIZADO.name())
                        .append("dataHoraInicio", periodo(de, ate)).append("pacienteId", new Document("$ne", null))),
                new Document("$group", new Document("_id", "$pacienteId").append("consultas", new Document("$sum", 1))),
                new Document("$group", new Document("_id", null).append("pacientes", new Document("$sum", 1))
                        .append("consultas", new Document("$sum", "$consultas"))
                        .append("comRetorno", new Document("$sum", new Document("$cond",
                                Arrays.asList(new Document("$gte", Arrays.asList("$consultas", 2)), 1, 0))))));
        List<Document> linhas = executar(Agendamento.class, pipeline);
        if (linhas.isEmpty()) {
            return new Atendimentos(0, 0, 0);
        }
        Document linha = linhas.get(0);
        return new Atendimentos(((Number) linha.get("pacientes")).longValue(), ((Number) linha.get("consultas")).longValue(),
                ((Number) linha.get("comRetorno")).longValue());
    }

    /**
     * Pacientes cuja última consulta realizada começou antes de {@code desde}, sem agendamento AGENDADO, CONFIRMADO ou
     * EM_ATENDIMENTO de {@code hoje} em diante e fora de {@code excluir}. Da última consulta mais recente para a mais antiga.
     */
    public Inativos inativos(String clinicaId, LocalDate desde, LocalDate hoje, Collection<String> excluir, long pular, int limite) {
        Document realizado = new Document("$eq", Arrays.asList("$status", StatusAgendamentoEnum.REALIZADO.name()));
        Document filtro = new Document("clinicaId", clinicaId)
                .append("pacienteId", new Document("$ne", null).append("$nin", new ArrayList<>(excluir)))
                .append("$or", List.of(new Document("status", StatusAgendamentoEnum.REALIZADO.name()),
                        new Document("status", new Document("$in", NA_AGENDA)).append("dataHoraInicio", new Document("$gte", paraData(hoje)))));
        List<Document> pipeline = List.of(
                new Document("$match", filtro),
                new Document("$group", new Document("_id", "$pacienteId")
                        .append("ultima", new Document("$max", new Document("$cond", Arrays.asList(realizado, "$dataHoraInicio", null))))
                        .append("consultas", new Document("$sum", new Document("$cond", Arrays.asList(realizado, 1, 0))))
                        .append("naAgenda", new Document("$max", new Document("$cond", Arrays.asList(realizado, 0, 1))))),
                new Document("$match", new Document("ultima", new Document("$lt", paraData(desde))).append("naAgenda", 0)),
                new Document("$facet", new Document("total", List.of(new Document("$count", "n")))
                        .append("itens", List.of(new Document("$sort", new Document("ultima", -1).append("_id", 1)),
                                new Document("$skip", pular), new Document("$limit", limite)))));
        Document resultado = executar(Agendamento.class, pipeline).get(0);
        List<Document> total = resultado.getList("total", Document.class);
        List<Inativo> itens = new ArrayList<>();
        for (Document linha : resultado.getList("itens", Document.class)) {
            LocalDate ultima = linha.getDate("ultima").toInstant().atZone(FusoGravacao.zona()).toLocalDate();
            itens.add(new Inativo(linha.get("_id").toString(), ultima, ((Number) linha.get("consultas")).longValue()));
        }
        return new Inativos(itens, total.isEmpty() ? 0 : ((Number) total.get(0).get("n")).longValue());
    }

    /** Ids dos pacientes inativados da clínica. */
    public Set<String> pacientesInativados(String clinicaId) {
        Set<String> ids = new HashSet<>();
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(Paciente.class))
                .find(new Document("clinicaId", clinicaId).append("ativo", false)).projection(new Document("_id", 1))
                .forEach(d -> ids.add(d.get("_id").toString()));
        return ids;
    }

    /** Pacientes cadastrados no período (createdAt é instante: dia de São Paulo), sem os inativados. */
    public List<NovoPaciente> novosPacientes(String clinicaId, LocalDate de, LocalDate ate) {
        List<NovoPaciente> novos = new ArrayList<>();
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(Paciente.class))
                .find(new Document("clinicaId", clinicaId).append("createdAt", instantes(de, ate)).append("ativo", new Document("$ne", false)))
                .projection(new Document("comoConheceu", 1))
                .forEach(d -> novos.add(new NovoPaciente(d.get("_id").toString(), texto(d.get("comoConheceu")))));
        return novos;
    }

    /** "Como conheceu" (nome gravado ou {@code null}) dos pacientes pedidos, da própria clínica; cadastro inexistente fica de fora. */
    public Map<String, String> canais(String clinicaId, Collection<String> ids) {
        List<Object> chaves = new ArrayList<>();
        for (String id : ids) {
            if (id != null) {
                chaves.add(ObjectId.isValid(id) ? new ObjectId(id) : id);
            }
        }
        Map<String, String> canais = new HashMap<>();
        if (chaves.isEmpty()) {
            return canais;
        }
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(Paciente.class))
                .find(new Document("clinicaId", clinicaId).append("_id", new Document("$in", chaves)))
                .projection(new Document("comoConheceu", 1))
                .forEach(d -> canais.put(d.get("_id").toString(), texto(d.get("comoConheceu"))));
        return canais;
    }

    /** Itens de estoque da clínica, só com os campos do relatório. */
    public List<Estoque> itensEstoque(String clinicaId) {
        Query consulta = new Query(Criteria.where("clinicaId").is(clinicaId));
        consulta.fields().include("nomeMaterial", "categoria", "quantidadeAtual", "quantidadeMinima", "unidadeMedida",
                "dataValidade", "valorCompra");
        return mongoTemplate.find(consulta, Estoque.class);
    }

    /** Dias de São Paulo de {@code de} a {@code ate}, inclusivos, como instantes (para carimbos como createdAt). */
    private static Document instantes(LocalDate de, LocalDate ate) {
        return new Document("$gte", Date.from(de.atStartOfDay(FusoBrasil.ZONA).toInstant()))
                .append("$lt", Date.from(ate.plusDays(1).atStartOfDay(FusoBrasil.ZONA).toInstant()));
    }

    private static String texto(Object valor) {
        return valor == null ? null : valor.toString();
    }

    private static <E extends Enum<E>> E enumOuNulo(Class<E> tipo, String nome) {
        try {
            return nome == null ? null : Enum.valueOf(tipo, nome);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Integer inteiro(Object valor) {
        return valor instanceof Number n ? n.intValue() : null;
    }

    private static BigDecimal reais(Object centavos) {
        return BigDecimal.valueOf(centavos == null ? 0 : ((Number) centavos).longValue(), 2);
    }

    private List<Document> executar(Class<?> tipo, List<Document> pipeline) {
        List<Document> linhas = new ArrayList<>();
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(tipo)).aggregate(pipeline).into(linhas);
        return linhas;
    }
}
