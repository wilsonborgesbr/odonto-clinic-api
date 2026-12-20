package com.example.demo.service;

import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Paciente;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.FusoGravacao;
import com.example.demo.util.JanelaProdutividade.Granularidade;
import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.DateOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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
import java.util.TreeSet;

/**
 * Base dos gráficos do painel: agregações do Mongo que devolvem séries por dia (ou por mês/ano, quando a métrica não
 * pode ser somada), que o chamador agrupa em Java. Todas as consultas começam por clinicaId.
 *
 * <p>Fusos: campos de horário de parede ou data de negócio (dataHoraInicio, dataVencimento, dataPagamento,
 * recebimentos.data) são agrupados no fuso de gravação da JVM ({@link FusoGravacao}), por isso dão o mesmo dia visto na
 * tela na VPS (UTC) e no ambiente local (São Paulo). Carimbos gerados pelo sistema (createdAt) são instantes reais e são
 * agrupados em America/Sao_Paulo, com fronteiras em instantes.
 */
@Service
public class AgregacaoDiariaService {

    private static final String FORMATO_DIA = "%Y-%m-%d";
    private static final String FORMATO_MES = "%Y-%m";
    private static final String FORMATO_ANO = "%Y";
    private static final String CHAVE_TOTAL = "total";
    private static final List<String> STATUS_EM_ABERTO = List.of(
            StatusFinanceiroEnum.PENDENTE.name(), StatusFinanceiroEnum.ATRASADO.name());

    /** Recebido (líquido), quantidade de recebimentos e pacientes distintos que pagaram em um bucket. */
    public record ResumoPagamentos(BigDecimal valor, long recebimentos, long pacientes) {}

    /** Saldo em aberto (valorTotal - valorPago) e quantidade de títulos com saldo. */
    public record SaldoAberto(BigDecimal valor, long titulos) {}

    /**
     * Uma fatia do que entrou no caixa (bucket, forma e origem), pela regra de {@link #resumirPagamentos}. {@code bruto}
     * nunca fica abaixo do líquido, então bruto - líquido é sempre a taxa. Origem: {@code ASAAS} ou {@code MANUAL}.
     */
    public record EntradaCaixa(String bucket, FormaPagamentoEnum forma, String origem, BigDecimal bruto, BigDecimal liquido,
                               long recebimentos, Set<Object> pacientes) {}

    /** Valor e quantidade. */
    public record Quantia(BigDecimal valor, long quantidade) {}

    private final MongoTemplate mongoTemplate;

    public AgregacaoDiariaService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** Agendamentos por dia de início; {@code de} e {@code ate} inclusivos. Dias sem registro não aparecem. */
    public Map<LocalDate, Long> contarAgendamentosPorDia(String clinicaId, LocalDate de, LocalDate ate,
                                                         Collection<StatusAgendamentoEnum> status, String dentistaId) {
        Criteria criterio = Criteria.where("clinicaId").is(clinicaId)
                .and("dataHoraInicio").gte(de.atStartOfDay()).lt(ate.plusDays(1).atStartOfDay());
        if (status != null && !status.isEmpty()) {
            criterio = criterio.and("status").in(status);
        }
        if (dentistaId != null) {
            criterio = criterio.and("dentistaId").is(dentistaId);
        }

        Aggregation agregacao = Aggregation.newAggregation(Agendamento.class,
                Aggregation.match(criterio),
                Aggregation.project().and(diaDe("dataHoraInicio")).as("dia"),
                Aggregation.group("dia").count().as("total"));

        Map<LocalDate, Long> porDia = new TreeMap<>();
        for (Document linha : mongoTemplate.aggregate(agregacao, Agendamento.class, Document.class).getMappedResults()) {
            porDia.put(LocalDate.parse(linha.getString("_id")), ((Number) linha.get("total")).longValue());
        }
        return porDia;
    }

    /** Receita em regime de caixa por dia, pela regra de {@link #resumirPagamentos}; {@code de} e {@code ate} inclusivos. */
    public Map<LocalDate, BigDecimal> somarReceitaPorDia(String clinicaId, LocalDate de, LocalDate ate) {
        Map<LocalDate, BigDecimal> porDia = new TreeMap<>();
        resumirPagamentos(clinicaId, de, ate, Granularidade.DIA)
                .forEach((chave, resumo) -> porDia.put(LocalDate.parse(chave), resumo.valor()));
        return porDia;
    }

    /**
     * Agendamentos por dia de início e status. {@code inicio} é inclusivo e {@code fimExclusivo} exclusivo, em horário de
     * parede de São Paulo; {@code dentistaId} é opcional.
     */
    public Map<LocalDate, Map<StatusAgendamentoEnum, Long>> contarAgendamentosPorDiaEStatus(
            String clinicaId, LocalDateTime inicio, LocalDateTime fimExclusivo, String dentistaId) {
        Document filtro = new Document("clinicaId", clinicaId)
                .append("dataHoraInicio", new Document("$gte", paraData(inicio)).append("$lt", paraData(fimExclusivo)));
        if (dentistaId != null) {
            filtro.append("dentistaId", dentistaId);
        }
        List<Document> pipeline = List.of(
                new Document("$match", filtro),
                new Document("$group", new Document("_id", new Document("dia", paraTexto("dataHoraInicio", FusoGravacao.idMongo(), FORMATO_DIA))
                        .append("status", "$status")).append("total", new Document("$sum", 1))));

        Map<LocalDate, Map<StatusAgendamentoEnum, Long>> porDia = new TreeMap<>();
        for (Document linha : executar(Agendamento.class, pipeline)) {
            Document id = linha.get("_id", Document.class);
            if (id.getString("status") == null) {
                continue;
            }
            porDia.computeIfAbsent(LocalDate.parse(id.getString("dia")), d -> new EnumMap<>(StatusAgendamentoEnum.class))
                    .merge(StatusAgendamentoEnum.valueOf(id.getString("status")), ((Number) linha.get("total")).longValue(), Long::sum);
        }
        return porDia;
    }

    /**
     * Pacientes cadastrados por dia de createdAt (ativos e inativos), no dia de São Paulo. createdAt é um instante
     * real, então as fronteiras também são instantes; {@code de} e {@code ate} inclusivos.
     */
    public Map<LocalDate, Long> contarNovosPacientesPorDia(String clinicaId, LocalDate de, LocalDate ate) {
        Document filtro = new Document("clinicaId", clinicaId).append("createdAt", new Document(
                "$gte", Date.from(de.atStartOfDay(FusoBrasil.ZONA).toInstant()))
                .append("$lt", Date.from(ate.plusDays(1).atStartOfDay(FusoBrasil.ZONA).toInstant())));
        List<Document> pipeline = List.of(
                new Document("$match", filtro),
                new Document("$group", new Document("_id", paraTexto("createdAt", FusoBrasil.ZONA.getId(), FORMATO_DIA))
                        .append("total", new Document("$sum", 1))));

        Map<LocalDate, Long> porDia = new TreeMap<>();
        for (Document linha : executar(Paciente.class, pipeline)) {
            porDia.put(LocalDate.parse(linha.getString("_id")), ((Number) linha.get("total")).longValue());
        }
        return porDia;
    }

    /**
     * O que entrou no caixa, pela regra oficial (docs/contrato-caixa-financeiro.md, a mesma de lib/caixa.ts no frontend),
     * agrupado em dia, mês ou ano, com pacientes distintos por bucket (distintos não somam de um bucket para o seguinte):
     * <ul>
     *   <li>cada recebimento não estornado conta no dia da sua {@code data}, pelo líquido (já sem a taxa do Asaas) ou, sem
     *       ele, pelo valor, em conta de qualquer status. O estorno parcial já reduziu o próprio recebimento;</li>
     *   <li>o que a conta PAGO recebeu antes do histórico (valorPago menos o histórico) conta na {@code dataPagamento}.</li>
     * </ul>
     * Com {@code granularidade} nula devolve um único bucket {@value #CHAVE_TOTAL} com o período inteiro. Chaves:
     * {@code AAAA-MM-DD}, {@code AAAA-MM} ou {@code AAAA}. {@code de} e {@code ate} inclusivos.
     */
    public Map<String, ResumoPagamentos> resumirPagamentos(String clinicaId, LocalDate de, LocalDate ate, Granularidade granularidade) {
        Document periodo = new Document("$gte", paraData(de)).append("$lt", paraData(ate.plusDays(1)));
        Map<String, SomaPagamentos> porBucket = new TreeMap<>();
        // Duas consultas, e não uma: ao abrir recebimentos[], o valorPago da conta se repetiria em cada item
        for (List<Document> entradas : List.of(recebimentosAtivos(clinicaId, periodo), pagoSemHistorico(clinicaId, periodo))) {
            List<Document> pipeline = new ArrayList<>(entradas);
            Object bucket = granularidade == null ? new Document("$literal", CHAVE_TOTAL)
                    : paraTexto("data", FusoGravacao.idMongo(), formato(granularidade));
            pipeline.add(new Document("$group", new Document("_id", new Document("b", bucket).append("p", "$pacienteId"))
                    .append("centavos", new Document("$sum", "$centavos"))
                    .append("recebimentos", new Document("$sum", 1))));
            for (Document linha : executar(ContaReceber.class, pipeline)) {
                Document id = linha.get("_id", Document.class);
                porBucket.computeIfAbsent(id.getString("b"), b -> new SomaPagamentos()).somar(id.get("p"),
                        BigDecimal.valueOf(((Number) linha.get("centavos")).longValue(), 2),
                        ((Number) linha.get("recebimentos")).longValue());
            }
        }

        Map<String, ResumoPagamentos> resumos = new TreeMap<>();
        porBucket.forEach((bucket, soma) -> resumos.put(bucket,
                new ResumoPagamentos(soma.valor, soma.recebimentos, soma.pacientes.size())));
        return resumos;
    }

    /** Junta as duas origens de um bucket; o paciente que aparece nas duas conta uma vez. */
    private static final class SomaPagamentos {
        private BigDecimal valor = BigDecimal.ZERO.setScale(2);
        private long recebimentos;
        private final Set<Object> pacientes = new HashSet<>();

        void somar(Object pacienteId, BigDecimal parcela, long quantidade) {
            valor = valor.add(parcela);
            recebimentos += quantidade;
            pacientes.add(pacienteId);
        }
    }

    /**
     * O que entrou no caixa, pela mesma regra e com o mesmo total de {@link #resumirPagamentos}, separado por forma e
     * origem. {@code forma} e {@code origem} opcionais filtram. Com {@code granularidade} nula o bucket é {@value #CHAVE_TOTAL}.
     */
    public List<EntradaCaixa> detalharPagamentos(String clinicaId, LocalDate de, LocalDate ate, Granularidade granularidade,
                                                 FormaPagamentoEnum forma, String origem) {
        Document periodo = new Document("$gte", paraData(de)).append("$lt", paraData(ate.plusDays(1)));
        List<EntradaCaixa> linhas = new ArrayList<>();
        for (List<Document> entradas : List.of(recebimentosAtivos(clinicaId, periodo), pagoSemHistorico(clinicaId, periodo))) {
            List<Document> pipeline = new ArrayList<>(entradas);
            pipeline.addAll(filtroFormaOrigem(forma, origem));
            Object bucket = granularidade == null ? new Document("$literal", CHAVE_TOTAL)
                    : paraTexto("data", FusoGravacao.idMongo(), formato(granularidade));
            pipeline.add(new Document("$group", new Document("_id", new Document("b", bucket).append("f", "$forma").append("o", "$origem"))
                    .append("bruto", new Document("$sum", new Document("$max", List.of("$valor", "$centavos"))))
                    .append("liquido", new Document("$sum", "$centavos"))
                    .append("recebimentos", new Document("$sum", 1))
                    .append("pacientes", new Document("$addToSet", "$pacienteId"))));
            for (Document linha : executar(ContaReceber.class, pipeline)) {
                Document id = linha.get("_id", Document.class);
                linhas.add(new EntradaCaixa(id.getString("b"), forma(id.getString("f")), id.getString("o"),
                        BigDecimal.valueOf(((Number) linha.get("bruto")).longValue(), 2),
                        BigDecimal.valueOf(((Number) linha.get("liquido")).longValue(), 2),
                        ((Number) linha.get("recebimentos")).longValue(), new HashSet<>(linha.getList("pacientes", Object.class))));
            }
        }
        return linhas;
    }

    /**
     * Receita líquida do período por paciente, pela mesma regra e com o mesmo total de {@link #resumirPagamentos}. Conta sem
     * paciente fica na chave {@code null}. Valores em reais com 2 casas.
     */
    public Map<String, BigDecimal> receitaPorPaciente(String clinicaId, LocalDate de, LocalDate ate) {
        Document periodo = new Document("$gte", paraData(de)).append("$lt", paraData(ate.plusDays(1)));
        Map<String, long[]> centavos = new HashMap<>();
        for (List<Document> entradas : List.of(recebimentosAtivos(clinicaId, periodo), pagoSemHistorico(clinicaId, periodo))) {
            List<Document> pipeline = new ArrayList<>(entradas);
            pipeline.add(new Document("$group", new Document("_id", "$pacienteId").append("liquido", new Document("$sum", "$centavos"))));
            for (Document linha : executar(ContaReceber.class, pipeline)) {
                Object id = linha.get("_id");
                centavos.computeIfAbsent(id == null ? null : id.toString(), k -> new long[1])[0] += ((Number) linha.get("liquido")).longValue();
            }
        }
        Map<String, BigDecimal> porPaciente = new HashMap<>();
        centavos.forEach((id, valor) -> porPaciente.put(id, BigDecimal.valueOf(valor[0], 2)));
        return porPaciente;
    }

    /**
     * Estornos totais e contestações no cartão pelo dia em que aconteceram (instante, no dia de São Paulo), e devoluções
     * parciais pelo dia do recebimento (o dia da devolução não é guardado). Informativo: nada disso entra no caixa.
     */
    public Quantia[] estornos(String clinicaId, LocalDate de, LocalDate ate, FormaPagamentoEnum forma, String origem) {
        Document noDia = new Document("$gte", Date.from(de.atStartOfDay(FusoBrasil.ZONA).toInstant()))
                .append("$lt", Date.from(ate.plusDays(1).atStartOfDay(FusoBrasil.ZONA).toInstant()));
        Document totais = new Document("estornadoEm", noDia);
        Document parciais = new Document("data", new Document("$gte", paraData(de)).append("$lt", paraData(ate.plusDays(1))))
                .append("estornadoEm", null).append("valorDevolvido", new Document("$gt", 0));
        return new Quantia[]{
                somarRecebimentos(clinicaId, totais, "$recebimentos.valor", forma, origem),
                somarRecebimentos(clinicaId, parciais, "$recebimentos.valorDevolvido", forma, origem)};
    }

    /** Recebimentos já contados no caixa que o Asaas só credita depois de {@code hoje}: posição atual da clínica inteira. */
    public Quantia aCreditarNoCartao(String clinicaId, LocalDate hoje) {
        Document condicao = new Document("creditoPrevistoEm", new Document("$gte", paraData(hoje.plusDays(1)))).append("estornadoEm", null);
        return somarRecebimentos(clinicaId, condicao, seNulo("$recebimentos.valorLiquido", "$recebimentos.valor"), null, null);
    }

    private Quantia somarRecebimentos(String clinicaId, Document condicao, Object valor, FormaPagamentoEnum forma, String origem) {
        Document doItem = new Document();
        condicao.forEach((campo, v) -> doItem.append("recebimentos." + campo, v));
        List<Document> pipeline = new ArrayList<>(List.of(
                new Document("$match", new Document("clinicaId", clinicaId).append("recebimentos", new Document("$elemMatch", condicao))),
                new Document("$unwind", "$recebimentos"),
                new Document("$match", doItem),
                new Document("$project", new Document("forma", FORMA_DO_RECEBIMENTO).append("origem", origem("$recebimentos.origem"))
                        .append("centavos", centavos(valor)))));
        pipeline.addAll(filtroFormaOrigem(forma, origem));
        pipeline.add(new Document("$group", new Document("_id", null).append("centavos", new Document("$sum", "$centavos"))
                .append("quantidade", new Document("$sum", 1))));
        for (Document linha : executar(ContaReceber.class, pipeline)) {
            return new Quantia(BigDecimal.valueOf(((Number) linha.get("centavos")).longValue(), 2), ((Number) linha.get("quantidade")).longValue());
        }
        return new Quantia(BigDecimal.ZERO.setScale(2), 0);
    }

    private static List<Document> filtroFormaOrigem(FormaPagamentoEnum forma, String origem) {
        Document filtro = new Document();
        if (forma != null) {
            filtro.append("forma", forma.name());
        }
        if (origem != null) {
            filtro.append("origem", origem);
        }
        return filtro.isEmpty() ? List.of() : List.of(new Document("$match", filtro));
    }

    /** Edição para paga e baixa manual são MANUAL; só o webhook do Asaas é ASAAS. */
    private static Document origem(String campo) {
        return new Document("$cond", Arrays.asList(new Document("$eq", Arrays.asList(campo, OrigemRecebimentoEnum.ASAAS.name())),
                OrigemRecebimentoEnum.ASAAS.name(), OrigemRecebimentoEnum.MANUAL.name()));
    }

    /**
     * Forma usada; nula só na baixa pelo contrato antigo (?valor=), em que ninguém escolheu outra forma: vale a forma
     * prevista da conta, gravada no recebimento. Só para os relatórios, sem mudar o que foi gravado.
     */
    static final Document FORMA_DO_RECEBIMENTO = new Document("$ifNull", Arrays.asList("$recebimentos.forma", "$recebimentos.formaPrevista"));

    private static FormaPagamentoEnum forma(String nome) {
        if (nome == null) {
            return null;
        }
        try {
            return FormaPagamentoEnum.valueOf(nome);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Um documento {@code {pacienteId, data, centavos}} por recebimento não estornado com data em {@code condicaoData}. */
    private static List<Document> recebimentosAtivos(String clinicaId, Document condicaoData) {
        return recebimentosAtivos(clinicaId, condicaoData, null, false);
    }

    /**
     * Com {@code detalhe}, cada documento traz também o recebimento, o dentista, o procedimento e o percentual retratado
     * da conta, e se é o recebimento de uma disputa de chargeback ganha (outro recebimento do mesmo pagamento do Asaas foi
     * estornado). {@code filtroConta} restringe as contas (ex.: um dentista); nulo não restringe.
     */
    private static List<Document> recebimentosAtivos(String clinicaId, Document condicaoData, Document filtroConta, boolean detalhe) {
        Document daClinica = new Document("clinicaId", clinicaId);
        if (filtroConta != null) {
            daClinica.putAll(filtroConta);
        }
        Document projecao = new Document("pacienteId", 1).append("data", "$recebimentos.data")
                .append("forma", FORMA_DO_RECEBIMENTO).append("origem", origem("$recebimentos.origem"))
                .append("valor", centavos("$recebimentos.valor"))
                .append("centavos", centavos(seNulo("$recebimentos.valorLiquido", "$recebimentos.valor")));
        List<Document> pipeline = new ArrayList<>();
        pipeline.add(new Document("$match", daClinica.append("recebimentos",
                new Document("$elemMatch", new Document("data", condicaoData).append("estornadoEm", null)))));
        if (detalhe) {
            pipeline.add(new Document("$addFields", new Document("_estornados", new Document("$map", new Document("input",
                    new Document("$filter", new Document("input", "$recebimentos").append("as", "r")
                            .append("cond", new Document("$ne", Arrays.asList(seNulo("$$r.estornadoEm", null), null)))))
                    .append("as", "r").append("in", "$$r.asaasPaymentId")))));
            projecao.append("recebimentoId", "$recebimentos._id").append("dentistaId", 1).append("procedimentoId", 1)
                    .append("percentual", "$percentualComissaoAplicado").append("origemPercentual", "$origemPercentualComissao")
                    .append("valorFixo", "$valorFixoComissaoCentavos").append("valorConta", centavos("$valorTotal"))
                    .append("parcelas", "$numeroParcelas").append("parcela", "$parcelaAtual")
                    .append("disputaGanha", new Document("$and", List.of(
                            new Document("$ne", Arrays.asList(seNulo("$recebimentos.asaasPaymentId", null), null)),
                            new Document("$in", List.of("$recebimentos.asaasPaymentId", "$_estornados")))));
        }
        pipeline.add(new Document("$unwind", "$recebimentos"));
        pipeline.add(new Document("$match", new Document("recebimentos.data", condicaoData).append("recebimentos.estornadoEm", null)));
        pipeline.add(new Document("$project", projecao));
        // Devolvido por inteiro em estornos parciais: não sobrou nada, então não é recebimento nem paciente pagante
        pipeline.add(new Document("$match", new Document("$or", List.of(new Document("valor", new Document("$gt", 0)),
                new Document("centavos", new Document("$gt", 0))))));
        return pipeline;
    }

    /** Um documento {@code {pacienteId, data, centavos}} por conta PAGO com valor recebido antes de existir o histórico. */
    private static List<Document> pagoSemHistorico(String clinicaId, Document condicaoData) {
        return pagoSemHistorico(clinicaId, condicaoData, null, false);
    }

    private static List<Document> pagoSemHistorico(String clinicaId, Document condicaoData, Document filtroConta, boolean detalhe) {
        Document ativos = new Document("$filter", new Document("input", seNulo("$recebimentos", List.of())).append("as", "r")
                .append("cond", new Document("$eq", Arrays.asList(seNulo("$$r.estornadoEm", null), null))));
        Document comHistorico = new Document("$sum", new Document("$map", new Document("input", ativos).append("as", "r")
                .append("in", centavos("$$r.valor"))));
        Document filtro = new Document("clinicaId", clinicaId);
        if (filtroConta != null) {
            filtro.putAll(filtroConta);
        }
        Document projecao = new Document("pacienteId", 1).append("data", "$dataPagamento")
                .append("forma", "$formaPagamento").append("origem", new Document("$literal", OrigemRecebimentoEnum.MANUAL.name()))
                .append("centavos", new Document("$subtract", List.of(centavos(seNulo("$valorPago", "$valorTotal")), comHistorico)));
        if (detalhe) {
            projecao.append("dentistaId", 1).append("procedimentoId", 1).append("percentual", "$percentualComissaoAplicado")
                    .append("origemPercentual", "$origemPercentualComissao")
                    .append("valorFixo", "$valorFixoComissaoCentavos").append("valorConta", centavos("$valorTotal"))
                    .append("parcelas", "$numeroParcelas").append("parcela", "$parcelaAtual");
        }
        return List.of(
                new Document("$match", filtro.append("status", StatusFinanceiroEnum.PAGO.name()).append("dataPagamento", condicaoData)),
                new Document("$project", projecao),
                new Document("$match", new Document("centavos", new Document("$gt", 0))));
    }

    /**
     * Uma linha do caixa (seção 1 do contrato), com o que a comissão e o faturamento por dentista precisam. Recebimento de
     * conta paga antes do histórico tem {@code recebimentoId} nulo. Valores em centavos: {@code bruto} é o que entrou antes
     * da taxa do Asaas (o mesmo bruto de /faturamento), {@code liquido} o que fica para a clínica.
     */
    public record LinhaCaixa(String contaId, String recebimentoId, String pacienteId, String dentistaId, String procedimentoId,
                             Double percentual, LocalDate data, long bruto, long liquido, boolean disputaGanha,
                             OrigemPercentualEnum origemPercentual, Long valorFixo, long valorConta, Integer parcelas,
                             Integer parcela) {}

    private static OrigemPercentualEnum origem(Object valor) {
        try {
            return valor == null ? null : OrigemPercentualEnum.valueOf(valor.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** As linhas do caixa do período, pela mesma regra e com o mesmo total de {@link #resumirPagamentos}. */
    public List<LinhaCaixa> linhasDoCaixa(String clinicaId, LocalDate de, LocalDate ate, Document filtroConta) {
        Document periodo = new Document("$gte", paraData(de)).append("$lt", paraData(ate.plusDays(1)));
        List<LinhaCaixa> linhas = new ArrayList<>();
        for (List<Document> pipeline : List.of(recebimentosAtivos(clinicaId, periodo, filtroConta, true),
                pagoSemHistorico(clinicaId, periodo, filtroConta, true))) {
            for (Document d : executar(ContaReceber.class, pipeline)) {
                long liquido = ((Number) d.get("centavos")).longValue();
                Number valor = (Number) d.get("valor");
                Object conta = d.get("_id");
                Object paciente = d.get("pacienteId");
                Number percentual = (Number) d.get("percentual");
                linhas.add(new LinhaCaixa(conta == null ? null : conta.toString(), texto(d.get("recebimentoId")),
                        paciente == null ? null : paciente.toString(), texto(d.get("dentistaId")), texto(d.get("procedimentoId")),
                        percentual == null ? null : percentual.doubleValue(),
                        d.getDate("data").toInstant().atZone(FusoGravacao.zona()).toLocalDate(),
                        Math.max(valor == null ? liquido : valor.longValue(), liquido), liquido,
                        Boolean.TRUE.equals(d.getBoolean("disputaGanha")), origem(d.get("origemPercentual")),
                        numero(d.get("valorFixo")) == null ? null : numero(d.get("valorFixo")).longValue(),
                        numero(d.get("valorConta")) == null ? 0 : numero(d.get("valorConta")).longValue(),
                        numero(d.get("parcelas")) == null ? null : numero(d.get("parcelas")).intValue(),
                        numero(d.get("parcela")) == null ? null : numero(d.get("parcela")).intValue()));
            }
        }
        return linhas;
    }

    private static Number numero(Object valor) {
        return valor instanceof Number n ? n : null;
    }

    private static String texto(Object valor) {
        return valor == null || valor.toString().isBlank() ? null : valor.toString();
    }

    /** Valor em centavos inteiros, arredondado item a item como {@code Math.round(valor * 100)} do frontend. */
    static Document centavos(Object valor) {
        return new Document("$floor", new Document("$add", List.of(
                new Document("$multiply", List.of(seNulo(valor, 0), 100)), 0.5)));
    }

    static Document seNulo(Object valor, Object padrao) {
        return new Document("$ifNull", Arrays.asList(valor, padrao));
    }

    /**
     * Saldo em aberto (valorTotal - valorPago, nunca negativo) das contas PENDENTE e ATRASADO por dia de dataVencimento;
     * {@code de} e {@code ate} inclusivos. Só entram títulos com saldo.
     */
    public Map<LocalDate, SaldoAberto> somarAReceberPorDia(String clinicaId, LocalDate de, LocalDate ate) {
        Document filtro = new Document("clinicaId", clinicaId)
                .append("status", new Document("$in", STATUS_EM_ABERTO))
                .append("dataVencimento", new Document("$gte", paraData(de)).append("$lt", paraData(ate.plusDays(1))));
        List<Document> pipeline = List.of(
                new Document("$match", filtro),
                new Document("$project", new Document("dia", paraTexto("dataVencimento", FusoGravacao.idMongo(), FORMATO_DIA))
                        .append("saldo", expressaoSaldo())),
                new Document("$match", new Document("saldo", new Document("$gt", 0))),
                new Document("$group", new Document("_id", "$dia")
                        .append("valor", new Document("$sum", "$saldo")).append("titulos", new Document("$sum", 1))));

        Map<LocalDate, SaldoAberto> porDia = new TreeMap<>();
        for (Document linha : executar(ContaReceber.class, pipeline)) {
            porDia.put(LocalDate.parse(linha.getString("_id")),
                    new SaldoAberto(dinheiro(linha.get("valor")), ((Number) linha.get("titulos")).longValue()));
        }
        return porDia;
    }

    /** Saldo em aberto de títulos que venceram antes de {@code antesDe} (inadimplência de períodos anteriores). */
    public SaldoAberto saldoEmAbertoVencidoAntesDe(String clinicaId, LocalDate antesDe) {
        Document filtro = new Document("clinicaId", clinicaId)
                .append("status", new Document("$in", STATUS_EM_ABERTO))
                .append("dataVencimento", new Document("$lt", paraData(antesDe)));
        List<Document> pipeline = List.of(
                new Document("$match", filtro),
                new Document("$project", new Document("saldo", expressaoSaldo())),
                new Document("$match", new Document("saldo", new Document("$gt", 0))),
                new Document("$group", new Document("_id", null)
                        .append("valor", new Document("$sum", "$saldo")).append("titulos", new Document("$sum", 1))));

        for (Document linha : executar(ContaReceber.class, pipeline)) {
            return new SaldoAberto(dinheiro(linha.get("valor")), ((Number) linha.get("titulos")).longValue());
        }
        return new SaldoAberto(BigDecimal.ZERO.setScale(2), 0);
    }

    /** Primeiro e último ano com agendamento (qualquer status), na data de parede; {@code null} se não houver. */
    public int[] faixaDeAnosAgendamentos(String clinicaId, String dentistaId) {
        Document filtro = new Document("clinicaId", clinicaId);
        if (dentistaId != null) {
            filtro.append("dentistaId", dentistaId);
        }
        return faixaDeAnos(Agendamento.class, filtro, "dataHoraInicio", FusoGravacao.zona());
    }

    /** Primeiro e último ano de cadastro de paciente, no ano de São Paulo; {@code null} se não houver. */
    public int[] faixaDeAnosNovosPacientes(String clinicaId) {
        return faixaDeAnos(Paciente.class, new Document("clinicaId", clinicaId), "createdAt", FusoBrasil.ZONA);
    }

    /** Primeiro e último ano com entrada no caixa, pela mesma regra de {@link #resumirPagamentos}; {@code null} se não houver. */
    public int[] faixaDeAnosPagamentos(String clinicaId) {
        Integer primeiro = anoExtremoDeRecebimento(clinicaId, true);
        Integer ultimo = primeiro == null ? null : anoExtremoDeRecebimento(clinicaId, false);
        int[] faixa = primeiro == null ? null : new int[]{primeiro, ultimo == null ? primeiro : Math.max(primeiro, ultimo)};
        List<Document> pipeline = new ArrayList<>(pagoSemHistorico(clinicaId, new Document("$type", "date")));
        pipeline.add(new Document("$group", new Document("_id", null).append("menor", new Document("$min", "$data"))
                .append("maior", new Document("$max", "$data"))));
        for (Document linha : executar(ContaReceber.class, pipeline)) {
            int menor = ano(linha.get("menor", Date.class), FusoGravacao.zona());
            int maior = ano(linha.get("maior", Date.class), FusoGravacao.zona());
            faixa = faixa == null ? new int[]{menor, maior}
                    : new int[]{Math.min(faixa[0], menor), Math.max(faixa[1], maior)};
        }
        return faixa;
    }

    /**
     * Ano do primeiro (ou último) recebimento ativo, sem agregar a clínica inteira no caso comum: a ponta do índice
     * (clinicaId, recebimentos.data) dá a data extrema de qualquer recebimento, inclusive estornado, e o ano dela vale se
     * tiver um recebimento ativo pela regra do caixa (conferido primeiro nos 7 dias junto da ponta, depois no resto do
     * ano). Se não tiver, o extremo sai da agregação exata só do intervalo que sobra.
     */
    private static final Duration JANELA_DA_PONTA = Duration.ofDays(7);

    private Integer anoExtremoDeRecebimento(String clinicaId, boolean primeiro) {
        Date ponta = pontaDosRecebimentos(clinicaId, primeiro);
        if (ponta == null) {
            return extremoAtivo(clinicaId, new Document("$type", "date"), primeiro);
        }
        int ano = ano(ponta, FusoGravacao.zona());
        Date inicioDoAno = paraData(LocalDate.of(ano, 1, 1));
        Date fimDoAno = paraData(LocalDate.of(ano + 1, 1, 1));
        Date limiteDaJanela = Date.from(ponta.toInstant().plus(primeiro ? JANELA_DA_PONTA : JANELA_DA_PONTA.negated()));
        Document janela = primeiro
                ? new Document("$gte", ponta).append("$lt", antes(limiteDaJanela, fimDoAno))
                : new Document("$gt", depois(limiteDaJanela, inicioDoAno)).append("$lte", ponta);
        Document restoDoAno = primeiro
                ? new Document("$gte", antes(limiteDaJanela, fimDoAno)).append("$lt", fimDoAno)
                : new Document("$gte", inicioDoAno).append("$lte", depois(limiteDaJanela, inicioDoAno));
        if (temRecebimentoAtivo(clinicaId, janela) || temRecebimentoAtivo(clinicaId, restoDoAno)) {
            return ano;
        }
        return extremoAtivo(clinicaId, primeiro ? new Document("$gte", fimDoAno) : new Document("$lt", inicioDoAno), primeiro);
    }

    private static Date antes(Date a, Date b) {
        return a.before(b) ? a : b;
    }

    private static Date depois(Date a, Date b) {
        return a.after(b) ? a : b;
    }

    /**
     * Data extrema entre todos os recebimentos da clínica, pela ordem do índice. O Mongo ordena uma lista pelo menor (ou
     * maior) elemento do documento inteiro, sem olhar o filtro; por isso não há filtro de intervalo aqui. No crescente,
     * um recebimento sem data poria a conta na frente com outra data: nesse caso a resposta é {@code null} e quem chama
     * agrega.
     */
    private Date pontaDosRecebimentos(String clinicaId, boolean primeiro) {
        Document filtro = new Document("clinicaId", clinicaId);
        if (primeiro) {
            filtro.append("recebimentos.data", new Document("$type", "date"));
        }
        int sentido = primeiro ? 1 : -1;
        Document conta = mongoTemplate.getCollection(mongoTemplate.getCollectionName(ContaReceber.class)).find(filtro)
                .projection(new Document("recebimentos.data", 1))
                .sort(new Document("clinicaId", sentido).append("recebimentos.data", sentido)).limit(1).first();
        if (conta == null || !(conta.get("recebimentos") instanceof List<?> recebimentos)) {
            return null;
        }
        Date ponta = null;
        for (Object item : recebimentos) {
            if (!(item instanceof Document r) || !(r.get("data") instanceof Date data)) {
                if (primeiro) {
                    return null;
                }
                continue;
            }
            if (ponta == null || (primeiro ? data.before(ponta) : data.after(ponta))) {
                ponta = data;
            }
        }
        return ponta;
    }

    private boolean temRecebimentoAtivo(String clinicaId, Document condicaoData) {
        if (!intervaloNaoVazio(condicaoData)) {
            return false;
        }
        List<Document> pipeline = new ArrayList<>(recebimentosAtivos(clinicaId, condicaoData));
        pipeline.add(new Document("$limit", 1));
        return !executar(ContaReceber.class, pipeline).isEmpty();
    }

    private Integer extremoAtivo(String clinicaId, Document condicaoData, boolean primeiro) {
        List<Document> pipeline = new ArrayList<>(recebimentosAtivos(clinicaId, condicaoData));
        pipeline.add(new Document("$group", new Document("_id", null).append("data", new Document(primeiro ? "$min" : "$max", "$data"))));
        for (Document linha : executar(ContaReceber.class, pipeline)) {
            return ano(linha.get("data", Date.class), FusoGravacao.zona());
        }
        return null;
    }

    private static boolean intervaloNaoVazio(Document intervalo) {
        Date de = (Date) (intervalo.containsKey("$gte") ? intervalo.get("$gte") : intervalo.get("$gt"));
        Date ate = (Date) (intervalo.containsKey("$lte") ? intervalo.get("$lte") : intervalo.get("$lt"));
        int comparacao = de.compareTo(ate);
        return comparacao < 0 || comparacao == 0 && intervalo.containsKey("$gte") && intervalo.containsKey("$lte");
    }

    /** Primeiro e último ano de vencimento de títulos em aberto; {@code null} se não houver. */
    public int[] faixaDeAnosAReceber(String clinicaId) {
        return faixaDeAnos(ContaReceber.class, new Document("clinicaId", clinicaId)
                .append("status", new Document("$in", STATUS_EM_ABERTO)), "dataVencimento", FusoGravacao.zona());
    }

    /**
     * Dias do intervalo ({@code de} e {@code ate} inclusivos) em que a clínica teve alguma movimentação: algum
     * agendamento (qualquer status), recebimento (inclusive baixa parcial), paciente cadastrado ou conta com vencimento
     * (qualquer status). Os outros dias são "sem expediente". Não considera filtro de dentista: é a atividade da clínica.
     */
    public Set<LocalDate> diasComMovimento(String clinicaId, LocalDate de, LocalDate ate) {
        Set<LocalDate> dias = new TreeSet<>();
        dias.addAll(contarAgendamentosPorDia(clinicaId, de, ate, null, null).keySet());
        resumirPagamentos(clinicaId, de, ate, Granularidade.DIA).keySet().forEach(chave -> dias.add(LocalDate.parse(chave)));
        dias.addAll(contarNovosPacientesPorDia(clinicaId, de, ate).keySet());
        dias.addAll(diasComVencimento(clinicaId, de, ate));
        return dias;
    }

    private Set<LocalDate> diasComVencimento(String clinicaId, LocalDate de, LocalDate ate) {
        List<String> todosOsStatus = Arrays.stream(StatusFinanceiroEnum.values()).map(Enum::name).toList();
        Document filtro = new Document("clinicaId", clinicaId)
                .append("status", new Document("$in", todosOsStatus))
                .append("dataVencimento", new Document("$gte", paraData(de)).append("$lt", paraData(ate.plusDays(1))));
        List<Document> pipeline = List.of(
                new Document("$match", filtro),
                new Document("$group", new Document("_id", paraTexto("dataVencimento", FusoGravacao.idMongo(), FORMATO_DIA))));
        Set<LocalDate> dias = new TreeSet<>();
        for (Document linha : executar(ContaReceber.class, pipeline)) {
            dias.add(LocalDate.parse(linha.getString("_id")));
        }
        return dias;
    }

    /** Chave que {@link #resumirPagamentos} usa para o bucket que começa em {@code inicio}. */
    public static String chaveDoBucket(Granularidade granularidade, LocalDate inicio) {
        return switch (granularidade) {
            case DIA -> inicio.format(DateTimeFormatter.ISO_LOCAL_DATE);
            case MES -> String.format("%04d-%02d", inicio.getYear(), inicio.getMonthValue());
            case ANO -> String.format("%04d", inicio.getYear());
        };
    }

    private int[] faixaDeAnos(Class<?> tipo, Document filtro, String campo, ZoneId zona) {
        Document comData = new Document(filtro).append(campo, new Document("$type", "date"));
        MongoCollection<Document> colecao = mongoTemplate.getCollection(mongoTemplate.getCollectionName(tipo));
        Document menor = colecao.find(comData).sort(new Document(campo, 1)).limit(1).first();
        Document maior = colecao.find(comData).sort(new Document(campo, -1)).limit(1).first();
        if (menor == null || maior == null) {
            return null;
        }
        return new int[]{ano(menor.get(campo, Date.class), zona), ano(maior.get(campo, Date.class), zona)};
    }

    private static int ano(Date data, ZoneId zona) {
        return data.toInstant().atZone(zona).getYear();
    }

    private List<Document> executar(Class<?> tipo, List<Document> pipeline) {
        List<Document> linhas = new ArrayList<>();
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(tipo)).aggregate(pipeline).into(linhas);
        return linhas;
    }

    /** Data de parede (LocalDate/LocalDateTime) como o conversor do Spring a grava: no fuso da JVM. */
    static Date paraData(LocalDate dia) {
        return Date.from(dia.atStartOfDay(FusoGravacao.zona()).toInstant());
    }

    static Date paraData(LocalDateTime horario) {
        return Date.from(horario.atZone(FusoGravacao.zona()).toInstant());
    }

    static Document paraTexto(String campo, String fuso, String formato) {
        return new Document("$dateToString", new Document("format", formato).append("date", "$" + campo).append("timezone", fuso));
    }

    static String formato(Granularidade granularidade) {
        return switch (granularidade) {
            case DIA -> FORMATO_DIA;
            case MES -> FORMATO_MES;
            case ANO -> FORMATO_ANO;
        };
    }

    private static Document expressaoSaldo() {
        return new Document("$max", List.of(0, new Document("$subtract", List.of(
                new Document("$ifNull", List.of("$valorTotal", 0)), new Document("$ifNull", List.of("$valorPago", 0))))));
    }

    private static BigDecimal dinheiro(Object valor) {
        double numero = valor == null ? 0.0 : ((Number) valor).doubleValue();
        return BigDecimal.valueOf(numero).setScale(2, RoundingMode.HALF_UP);
    }

    private static DateOperators.DateToString diaDe(String campo) {
        return DateOperators.dateOf(campo)
                .withTimezone(DateOperators.Timezone.valueOf(FusoGravacao.idMongo()))
                .toString(FORMATO_DIA);
    }
}
