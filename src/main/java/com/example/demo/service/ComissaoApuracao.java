package com.example.demo.service;

import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.TipoCalculoRegraEnum;
import com.example.demo.util.Parcelamento;
import com.example.demo.enums.BaseComissaoEnum;
import com.example.demo.enums.MotivoAjusteComissaoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoItemComissaoEnum;
import com.example.demo.model.AjusteComissao;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.FechamentoComissao;
import com.example.demo.model.Procedimento;
import com.example.demo.model.Recebimento;
import com.example.demo.util.FusoGravacao;
import com.example.demo.enums.TipoDiariaEnum;
import com.example.demo.model.DiariaDentista;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * O cálculo das comissões (docs/contrato-modulo-relatorios.md, seções 16 e 18): os itens de hoje, os itens já fechados e
 * a conciliação que transforma em ajuste o que mudou num item depois do fechamento. Valores em centavos.
 */
@Service
public class ComissaoApuracao {

    private static final Logger log = LoggerFactory.getLogger(ComissaoApuracao.class);
    private static final int TENTATIVAS = 5;
    private static final int LOTE = 2_000;
    private static final BigDecimal CEM = BigDecimal.valueOf(100);

    private final MongoTemplate mongoTemplate;
    private final AgregacaoDiariaService caixa;
    private Clock relogio = Clock.systemUTC();

    public ComissaoApuracao(MongoTemplate mongoTemplate, AgregacaoDiariaService caixa) {
        this.mongoTemplate = mongoTemplate;
        this.caixa = caixa;
    }

    /**
     * Um item pelo estado de hoje. {@code percentualRetratado} e {@code valorFixoRetratado} são os da conta (ou do
     * procedimento); os dois nulos usam o padrão do dentista. {@code recebido} (bruto), {@code valorParcela},
     * {@code parcelas} e {@code parcela} servem ao valor fixo proporcional dos recebimentos.
     */
    public record ItemAtual(String chave, TipoItemComissaoEnum tipo, String contaReceberId, String recebimentoId,
                            String procedimentoId, String pacienteId, String dentistaId, LocalDate data, long valorBase,
                            Double percentualRetratado, boolean disputaGanha, String diariaId, TipoDiariaEnum tipoDiaria,
                            OrigemPercentualEnum origemRetrato, Long valorFixoRetratado, long recebido, long valorParcela,
                            Integer parcelas, Integer parcela) {}

    /** Como o item rende: percentual ou valor fixo em centavos (só um dos dois); os dois nulos, sem comissão. */
    public record Calculo(Double percentual, Long valorFixo) {
        public static final Calculo NENHUM = new Calculo(null, null);

        public boolean fixo() {
            return valorFixo != null && valorFixo > 0;
        }

        public boolean temComissao() {
            return fixo() || (percentual != null && percentual > 0);
        }
    }

    /** Um item num fechamento ativo (FECHADO ou PAGO). */
    public record Fechado(String fechamentoId, String dentistaId, FechamentoComissao.Item item) {}

    /** Soma dos itens congelados de um dentista com data no período. */
    public record Congelado(long valorBase, long comissao, long itens, long diarias) {}

    public static String chaveRecebimento(String contaId, String recebimentoId) {
        return "r:" + contaId + ":" + recebimentoId;
    }

    public static String chaveLegado(String contaId) {
        return "l:" + contaId;
    }

    public static String chaveProcedimento(String procedimentoId) {
        return "p:" + procedimentoId;
    }

    public static String chaveDiaria(String diariaId) {
        return "d:" + diariaId;
    }

    /** O que o item rende ao dentista: a diária vale ela mesma; os demais, base × percentual. */
    public static long valorDoItem(TipoItemComissaoEnum tipo, long base, Double percentual) {
        return tipo == TipoItemComissaoEnum.DIARIA ? Math.max(0, base) : comissao(base, percentual);
    }

    /** Comissão de um item de hoje: a diária vale ela mesma; o valor fixo, a parte dele; o percentual, base × percentual. */
    public static long comissaoDoItem(ItemAtual i, Calculo c) {
        if (i.tipo() == TipoItemComissaoEnum.DIARIA) {
            return Math.max(0, i.valorBase());
        }
        if (c.fixo()) {
            long parte = parteFixa(i, c.valorFixo());
            return i.tipo() == TipoItemComissaoEnum.PROCEDIMENTO ? parte : proporcional(parte, i.recebido(), i.valorParcela());
        }
        return comissao(i.valorBase(), c.percentual());
    }

    /** O valor fixo que cabe ao item: inteiro no procedimento; nos recebimentos, a parte da parcela (Parcelamento.dividir). */
    public static long parteFixa(ItemAtual i, long valorFixo) {
        return i.tipo() == TipoItemComissaoEnum.PROCEDIMENTO ? valorFixo
                : Parcelamento.parteEmCentavos(valorFixo, i.parcelas(), i.parcela());
    }

    /** A parte proporcional ao que o paciente pagou: parte × min(recebido, parcela) ÷ parcela, meio para cima. */
    public static long proporcional(long parte, long recebido, long valorParcela) {
        if (parte <= 0 || recebido <= 0 || valorParcela <= 0) {
            return 0;
        }
        return BigDecimal.valueOf(parte).multiply(BigDecimal.valueOf(Math.min(recebido, valorParcela)))
                .divide(BigDecimal.valueOf(valorParcela), 0, RoundingMode.HALF_UP).longValue();
    }

    /** Comissão de um item: base × percentual ÷ 100, meio para cima, em centavos. Sem percentual (ou zero), zero. */
    public static long comissao(long base, Double percentual) {
        if (percentual == null || percentual <= 0 || base <= 0) {
            return 0;
        }
        return BigDecimal.valueOf(base).multiply(BigDecimal.valueOf(percentual)).divide(CEM, 0, RoundingMode.HALF_UP).longValue();
    }

    /** Centavos como a regra do caixa arredonda ({@code floor(valor × 100 + 0,5)}); nulo, NaN ou infinito valem zero. */
    static long centavos(Double valor) {
        return valor == null || !Double.isFinite(valor) ? 0 : (long) Math.floor(valor * 100 + 0.5);
    }

    // ───────────── itens de hoje ─────────────

    /** Os itens da base com data no período, de um dentista ou de todos ({@code dentistaId} nulo). Sem a trava entre bases. */
    public List<ItemAtual> itensAtuais(String clinicaId, BaseComissaoEnum base, LocalDate de, LocalDate ate, String dentistaId) {
        List<ItemAtual> itens = new ArrayList<>();
        if (base == BaseComissaoEnum.PRODUZIDO) {
            Criteria c = Criteria.where("clinicaId").is(clinicaId).and("status").is(StatusProcedimentoEnum.CONCLUIDO)
                    .and("dataRealizacao").gte(de).lte(ate);
            if (dentistaId != null) {
                c.and("dentistaId").is(dentistaId);
            }
            Query q = Query.query(c);
            q.fields().include("pacienteId", "dentistaId", "dataRealizacao", "valor", "percentualComissaoAplicado", "origemPercentualComissao",
                    "valorFixoComissaoCentavos");
            for (Procedimento p : mongoTemplate.find(q, Procedimento.class)) {
                long valor = centavos(p.getValor());
                String dentista = vazioComoNulo(p.getDentistaId());
                // Valor zero com dentista (convênio) entra: pode render valor fixo; a apuração ignora o que não rende
                if (valor > 0 || dentista != null) {
                    itens.add(new ItemAtual(chaveProcedimento(p.getId()), TipoItemComissaoEnum.PROCEDIMENTO, null, null, p.getId(),
                            p.getPacienteId(), dentista, p.getDataRealizacao(), Math.max(0, valor),
                            p.getPercentualComissaoAplicado(), false, null, null, p.getOrigemPercentualComissao(),
                            p.getValorFixoComissaoCentavos(), 0, 0, null, null));
                }
            }
            return itens;
        }
        Document filtro = dentistaId == null ? null : new Document("dentistaId", dentistaId);
        for (AgregacaoDiariaService.LinhaCaixa l : caixa.linhasDoCaixa(clinicaId, de, ate, filtro)) {
            long valor = Math.max(0, base == BaseComissaoEnum.RECEBIDO_BRUTO ? l.bruto() : l.liquido());
            // Líquido zero com bruto pago ainda rende valor fixo (que usa o bruto); a apuração descarta os demais
            if (valor <= 0 && l.bruto() <= 0) {
                continue;
            }
            boolean legado = l.recebimentoId() == null;
            itens.add(new ItemAtual(legado ? chaveLegado(l.contaId()) : chaveRecebimento(l.contaId(), l.recebimentoId()),
                    legado ? TipoItemComissaoEnum.RECEBIMENTO_LEGADO : TipoItemComissaoEnum.RECEBIMENTO, l.contaId(),
                    l.recebimentoId(), l.procedimentoId(), l.pacienteId(), l.dentistaId(), l.data(), valor, l.percentual(),
                    l.disputaGanha(), null, null, l.origemPercentual(), l.valorFixo(), l.bruto(), l.valorConta(), l.parcelas(),
                    l.parcela()));
        }
        return itens;
    }

    /** As diárias de atendimento com data no período, de um dentista ou de todos. */
    public List<ItemAtual> diarias(String clinicaId, LocalDate de, LocalDate ate, String dentistaId) {
        Criteria c = Criteria.where("clinicaId").is(clinicaId).and("data").gte(de).lte(ate);
        if (dentistaId != null) {
            c.and("dentistaId").is(dentistaId);
        }
        Query q = Query.query(c);
        q.fields().include("dentistaId", "data", "tipo", "valor");
        return mongoTemplate.find(q, DiariaDentista.class).stream()
                .map(d -> new ItemAtual(chaveDiaria(d.getId()), TipoItemComissaoEnum.DIARIA, null, null, null, null, d.getDentistaId(),
                        d.getData(), Math.max(0, nulo(d.getValor())), null, false, d.getId(), d.getTipo(), null, null, 0, 0, null, null))
                .toList();
    }

    /**
     * Tira os itens que a troca de base pagaria em dobro: na base de recebido, os de conta cujo procedimento já entrou num
     * fechamento pela base PRODUZIDO; na base PRODUZIDO, o procedimento com algum recebimento de conta dele já fechado.
     */
    public List<ItemAtual> semDobraEntreBases(String clinicaId, List<ItemAtual> itens) {
        Set<String> procedimentos = itens.stream().map(ItemAtual::procedimentoId).filter(id -> id != null).collect(Collectors.toSet());
        if (procedimentos.isEmpty()) {
            return itens;
        }
        Set<String> fechadosComoProcedimento = new HashSet<>();
        Set<String> fechadosPorRecebimento = new HashSet<>();
        for (List<String> lote : lotes(procedimentos)) {
            List<Document> pipeline = List.of(
                    new Document("$match", new Document("clinicaId", clinicaId).append("travaItens", true)
                            .append("itens.procedimentoId", new Document("$in", lote))),
                    new Document("$unwind", "$itens"),
                    new Document("$match", new Document("itens.procedimentoId", new Document("$in", lote))),
                    new Document("$project", new Document("p", "$itens.procedimentoId").append("t", "$itens.tipo")));
            for (Document d : agregar(FechamentoComissao.class, pipeline)) {
                (TipoItemComissaoEnum.PROCEDIMENTO.name().equals(d.getString("t")) ? fechadosComoProcedimento : fechadosPorRecebimento)
                        .add(d.getString("p"));
            }
        }
        return itens.stream().filter(i -> i.procedimentoId() == null || !(i.tipo() == TipoItemComissaoEnum.PROCEDIMENTO
                ? fechadosPorRecebimento.contains(i.procedimentoId())
                : fechadosComoProcedimento.contains(i.procedimentoId()))).toList();
    }

    // ───────────── itens fechados ─────────────

    /** Os itens destas chaves que estão em fechamento ativo. */
    public Map<String, Fechado> fechadosPorChave(String clinicaId, Collection<String> chaves) {
        Map<String, Fechado> fechados = new HashMap<>();
        for (List<String> lote : lotes(chaves)) {
            fechados(clinicaId, new Document("itens.chave", new Document("$in", lote)), null)
                    .forEach(f -> fechados.put(f.item().getChave(), f));
        }
        return fechados;
    }

    /** Soma dos itens congelados com data no período, por dentista do fechamento. */
    public Map<String, Congelado> congeladosNoPeriodo(String clinicaId, LocalDate de, LocalDate ate, String dentistaId) {
        Document dataNoPeriodo = new Document("$gte", AgregacaoDiariaService.paraData(de))
                .append("$lt", AgregacaoDiariaService.paraData(ate.plusDays(1)));
        Document filtro = new Document("clinicaId", clinicaId).append("travaItens", true).append("itens.data", dataNoPeriodo);
        if (dentistaId != null) {
            filtro.append("dentistaId", dentistaId);
        }
        List<Document> pipeline = List.of(new Document("$match", filtro), new Document("$unwind", "$itens"),
                new Document("$match", new Document("itens.data", dataNoPeriodo)),
                new Document("$group", new Document("_id", "$dentistaId")
                        .append("base", new Document("$sum", seNaoDiaria("$itens.valorBase", 0)))
                        .append("comissao", new Document("$sum", seNaoDiaria("$itens.valorComissao", 0)))
                        .append("itens", new Document("$sum", seNaoDiaria(1, 0)))
                        .append("diarias", new Document("$sum", seNaoDiaria(0, "$itens.valorComissao")))));
        Map<String, Congelado> porDentista = new HashMap<>();
        for (Document d : agregar(FechamentoComissao.class, pipeline)) {
            porDentista.put(d.getString("_id"), new Congelado(((Number) d.get("base")).longValue(),
                    ((Number) d.get("comissao")).longValue(), ((Number) d.get("itens")).longValue(),
                    ((Number) d.get("diarias")).longValue()));
        }
        return porDentista;
    }

    private static Document seNaoDiaria(Object sim, Object nao) {
        return new Document("$cond", List.of(new Document("$ne", List.of("$itens.tipo", TipoItemComissaoEnum.DIARIA.name())), sim, nao));
    }

    private List<Fechado> fechados(String clinicaId, Document filtroItem, String dentistaId) {
        Document filtro = new Document("clinicaId", clinicaId).append("travaItens", true);
        if (dentistaId != null) {
            filtro.append("dentistaId", dentistaId);
        }
        filtro.putAll(filtroItem);
        List<Document> pipeline = List.of(new Document("$match", filtro), new Document("$unwind", "$itens"),
                new Document("$match", filtroItem),
                new Document("$project", new Document("dentistaId", 1).append("item", "$itens")));
        List<Fechado> fechados = new ArrayList<>();
        for (Document d : agregar(FechamentoComissao.class, pipeline)) {
            FechamentoComissao.Item item = mongoTemplate.getConverter().read(FechamentoComissao.Item.class, d.get("item", Document.class));
            fechados.add(new Fechado(d.get("_id").toString(), d.getString("dentistaId"), item));
        }
        return fechados;
    }

    // ───────────── ajustes ─────────────

    /**
     * Ajustes ainda fora de fechamento ativo, de um dentista ou de todos. Um ajuste já gravado num fechamento ativo, mas
     * sem a marca (queda entre gravar o fechamento e marcar os ajustes), recebe a marca aqui e não volta a ficar pendente.
     */
    public List<AjusteComissao> ajustesPendentes(String clinicaId, String dentistaId) {
        Criteria c = Criteria.where("clinicaId").is(clinicaId).and("fechamentoId").is(null);
        if (dentistaId != null) {
            c.and("dentistaId").is(dentistaId);
        }
        List<AjusteComissao> sem = mongoTemplate.find(Query.query(c), AjusteComissao.class);
        if (sem.isEmpty()) {
            return sem;
        }
        Map<String, String> incluidos = new HashMap<>();
        for (List<String> lote : lotes(sem.stream().map(AjusteComissao::getChave).toList())) {
            List<Document> pipeline = List.of(
                    new Document("$match", new Document("clinicaId", clinicaId).append("travaAjustes", true)
                            .append("ajustes.chave", new Document("$in", lote))),
                    new Document("$unwind", "$ajustes"),
                    new Document("$match", new Document("ajustes.chave", new Document("$in", lote))),
                    new Document("$project", new Document("chave", "$ajustes.chave")));
            agregar(FechamentoComissao.class, pipeline).forEach(d -> incluidos.put(d.getString("chave"), d.get("_id").toString()));
        }
        incluidos.forEach((chave, fechamentoId) -> mongoTemplate.updateFirst(
                Query.query(Criteria.where("clinicaId").is(clinicaId).and("chave").is(chave).and("fechamentoId").is(null)),
                new Update().set("fechamentoId", fechamentoId), AjusteComissao.class));
        // Ajuste nascido no instante em que o fechamento de origem era cancelado: o item voltou a ficar aberto, não há o
        // que ajustar
        Set<String> origens = sem.stream().map(AjusteComissao::getFechamentoOrigemId).filter(id -> id != null).collect(Collectors.toSet());
        Query ativos = Query.query(Criteria.where("clinicaId").is(clinicaId).and("id").in(origens).and("travaItens").is(true));
        ativos.fields().include("_id");
        Set<String> origensAtivas = mongoTemplate.find(ativos, FechamentoComissao.class).stream().map(FechamentoComissao::getId)
                .collect(Collectors.toSet());
        return sem.stream().filter(a -> !incluidos.containsKey(a.getChave()) && origensAtivas.contains(a.getFechamentoOrigemId()))
                .sorted(Comparator.comparing(AjusteComissao::getCriadoEm, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(AjusteComissao::getChave))
                .toList();
    }

    /** Confere os itens fechados desta conta. Nunca falha: o fechamento seguinte confere de novo. */
    public void conciliarContaSemFalhar(String clinicaId, String contaId) {
        try {
            conciliar(clinicaId, fechados(clinicaId, new Document("itens.contaReceberId", contaId), null));
        } catch (RuntimeException e) {
            log.warn("Não foi possível conferir a comissão da conta a receber {} da clínica {}: {}", contaId, clinicaId,
                    e.getClass().getSimpleName());
        }
    }

    /** Confere os itens fechados deste procedimento (base PRODUZIDO). Nunca falha. */
    public void conciliarProcedimentoSemFalhar(String clinicaId, String procedimentoId) {
        try {
            conciliar(clinicaId, fechados(clinicaId, new Document("itens.procedimentoId", procedimentoId)
                    .append("itens.tipo", TipoItemComissaoEnum.PROCEDIMENTO.name()), null));
        } catch (RuntimeException e) {
            log.warn("Não foi possível conferir a comissão do procedimento {} da clínica {}: {}", procedimentoId, clinicaId,
                    e.getClass().getSimpleName());
        }
    }

    /** Confere todos os itens já fechados de um dentista, antes de um fechamento novo. Devolve quantos ajustes nasceram. */
    public int conciliarDentista(String clinicaId, String dentistaId) {
        return conciliar(clinicaId, fechados(clinicaId, new Document(), dentistaId));
    }

    /** Estado de um item fechado hoje: a base que ele teria, o bruto recebido (valor fixo) e por que mudou. */
    private record Estado(long base, long recebido, MotivoAjusteComissaoEnum motivo) {

        Estado(long base, MotivoAjusteComissaoEnum motivo) {
            this(base, base, motivo);
        }
    }

    /**
     * Valor fixo devido hoje, pelos valores congelados: o procedimento rende a parte inteira enquanto existir e estiver
     * concluído (o valor dele não importa); o recebimento, a parte proporcional ao bruto que continua recebido.
     */
    private static long devidaFixa(FechamentoComissao.Item item, Estado estado) {
        long parte = nulo(item.getValorFixoCentavos());
        if (item.getTipo() == TipoItemComissaoEnum.PROCEDIMENTO) {
            return estado.motivo() == MotivoAjusteComissaoEnum.VALOR_ALTERADO ? parte : 0;
        }
        return proporcional(parte, estado.recebido(), nulo(item.getValorParcelaCentavos()));
    }

    /**
     * Para cada item fechado, a comissão devida hoje (base atual, percentual e tipo de base congelados) menos o que já foi
     * lançado (item mais ajustes) vira um ajuste. Ajuste igual gravado ao mesmo tempo esbarra no índice único da chave e
     * a conta é refeita: rodar duas vezes não duplica.
     */
    int conciliar(String clinicaId, List<Fechado> fechados) {
        if (fechados.isEmpty()) {
            return 0;
        }
        Set<String> contaIds = new HashSet<>();
        Set<String> procedimentoIds = new HashSet<>();
        Set<String> diariaIds = new HashSet<>();
        for (Fechado f : fechados) {
            if (f.item().getTipo() == TipoItemComissaoEnum.DIARIA) {
                diariaIds.add(f.item().getDiariaId());
            } else if (f.item().getTipo() == TipoItemComissaoEnum.PROCEDIMENTO) {
                procedimentoIds.add(f.item().getProcedimentoId());
            } else {
                contaIds.add(f.item().getContaReceberId());
            }
        }
        Map<String, ContaReceber> contas = porId(clinicaId, contaIds, ContaReceber.class, ContaReceber::getId,
                "status", "dataPagamento", "valorPago", "valorTotal",
                "recebimentos.id", "recebimentos.valor", "recebimentos.valorLiquido", "recebimentos.estornadoEm");
        Map<String, Procedimento> procedimentos = porId(clinicaId, procedimentoIds, Procedimento.class, Procedimento::getId,
                "status", "valor");
        Map<String, DiariaDentista> diarias = porId(clinicaId, diariaIds, DiariaDentista.class, DiariaDentista::getId, "valor");
        Map<String, List<AjusteComissao>> ajustes = ajustesPorItem(clinicaId,
                fechados.stream().map(f -> f.item().getChave()).collect(Collectors.toSet()));

        int criados = 0;
        for (Fechado f : fechados) {
            FechamentoComissao.Item item = f.item();
            Estado estado = estado(item, contas, procedimentos, diarias);
            long devida = item.getTipoCalculo() == TipoCalculoRegraEnum.VALOR_FIXO ? devidaFixa(item, estado)
                    : valorDoItem(item.getTipo(), estado.base(), item.getPercentual());
            for (int tentativa = 1; tentativa <= TENTATIVAS; tentativa++) {
                List<AjusteComissao> doItem = ajustes.getOrDefault(item.getChave(), List.of());
                List<AjusteComissao> daOrigem = doItem.stream().filter(a -> f.fechamentoId().equals(a.getFechamentoOrigemId())).toList();
                long lancado = nulo(item.getValorComissao()) + daOrigem.stream().mapToLong(a -> nulo(a.getValor())).sum();
                long diferenca = devida - lancado;
                long baseAnterior = daOrigem.isEmpty() ? nulo(item.getValorBase()) : nulo(daOrigem.get(daOrigem.size() - 1).getValorBaseAtual());
                if (diferenca == 0) {
                    break;
                }
                AjusteComissao novo = AjusteComissao.builder().clinicaId(clinicaId).dentistaId(f.dentistaId())
                        .chave(item.getChave() + "#" + (doItem.size() + 1)).itemChave(item.getChave())
                        .fechamentoOrigemId(f.fechamentoId()).motivo(estado.motivo()).tipo(item.getTipo())
                        .contaReceberId(item.getContaReceberId()).recebimentoId(item.getRecebimentoId())
                        .procedimentoId(item.getProcedimentoId()).diariaId(item.getDiariaId()).pacienteId(item.getPacienteId())
                        .valorBaseAnterior(baseAnterior).valorBaseAtual(estado.base()).percentual(item.getPercentual())
                        .valorFixoCentavos(item.getValorFixoCentavos())
                        .valor(diferenca).criadoEm(FusoGravacao.agora(relogio)).build();
                try {
                    mongoTemplate.insert(novo);
                    criados++;
                    break;
                } catch (DuplicateKeyException e) {
                    ajustes.putAll(ajustesPorItem(clinicaId, Set.of(item.getChave())));
                }
            }
        }
        return criados;
    }

    private Estado estado(FechamentoComissao.Item item, Map<String, ContaReceber> contas, Map<String, Procedimento> procedimentos,
                          Map<String, DiariaDentista> diarias) {
        if (item.getTipo() == TipoItemComissaoEnum.DIARIA) {
            DiariaDentista d = diarias.get(item.getDiariaId());
            return d == null ? new Estado(0, MotivoAjusteComissaoEnum.EXCLUIDO)
                    : new Estado(Math.max(0, nulo(d.getValor())), MotivoAjusteComissaoEnum.VALOR_ALTERADO);
        }
        if (item.getTipo() == TipoItemComissaoEnum.PROCEDIMENTO) {
            Procedimento p = procedimentos.get(item.getProcedimentoId());
            if (p == null) {
                return new Estado(0, MotivoAjusteComissaoEnum.EXCLUIDO);
            }
            if (p.getStatus() != StatusProcedimentoEnum.CONCLUIDO) {
                return new Estado(0, MotivoAjusteComissaoEnum.PROCEDIMENTO_ALTERADO);
            }
            return new Estado(Math.max(0, centavos(p.getValor())), MotivoAjusteComissaoEnum.VALOR_ALTERADO);
        }
        ContaReceber conta = contas.get(item.getContaReceberId());
        if (conta == null) {
            return new Estado(0, MotivoAjusteComissaoEnum.EXCLUIDO);
        }
        List<Recebimento> recebimentos = conta.getRecebimentos() == null ? List.of() : conta.getRecebimentos();
        if (item.getTipo() == TipoItemComissaoEnum.RECEBIMENTO_LEGADO) {
            if (conta.getStatus() != StatusFinanceiroEnum.PAGO || conta.getDataPagamento() == null) {
                return new Estado(0, MotivoAjusteComissaoEnum.VALOR_ALTERADO);
            }
            long comHistorico = recebimentos.stream().filter(r -> r.getEstornadoEm() == null).mapToLong(r -> centavos(r.getValor())).sum();
            long pago = centavos(conta.getValorPago() != null ? conta.getValorPago() : conta.getValorTotal());
            return new Estado(Math.max(0, pago - comHistorico), MotivoAjusteComissaoEnum.VALOR_ALTERADO);
        }
        Recebimento r = recebimentos.stream().filter(x -> item.getRecebimentoId().equals(x.getId())).findFirst().orElse(null);
        if (r == null) {
            return new Estado(0, MotivoAjusteComissaoEnum.EXCLUIDO);
        }
        if (r.getEstornadoEm() != null) {
            return new Estado(0, MotivoAjusteComissaoEnum.ESTORNO);
        }
        long valor = centavos(r.getValor());
        long liquido = centavos(r.getValorLiquido() != null ? r.getValorLiquido() : r.getValor());
        long base = item.getBaseCalculo() == BaseComissaoEnum.RECEBIDO_BRUTO ? Math.max(valor, liquido) : liquido;
        return new Estado(valor <= 0 && liquido <= 0 ? 0 : Math.max(0, base), Math.max(0, Math.max(valor, liquido)),
                MotivoAjusteComissaoEnum.VALOR_ALTERADO);
    }

    /** Todos os ajustes destes itens, em ordem de criação (a da chave {@code #n}). */
    private Map<String, List<AjusteComissao>> ajustesPorItem(String clinicaId, Collection<String> chaves) {
        Map<String, List<AjusteComissao>> porItem = new HashMap<>();
        for (List<String> lote : lotes(chaves)) {
            mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(clinicaId).and("itemChave").in(lote)), AjusteComissao.class)
                    .forEach(a -> porItem.computeIfAbsent(a.getItemChave(), k -> new ArrayList<>()).add(a));
        }
        porItem.values().forEach(l -> l.sort(Comparator.comparingInt(ComissaoApuracao::sequencia)));
        return porItem;
    }

    private static int sequencia(AjusteComissao a) {
        String chave = a.getChave();
        int i = chave == null ? -1 : chave.lastIndexOf('#');
        try {
            return i < 0 ? 0 : Integer.parseInt(chave.substring(i + 1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Só os campos que a conferência lê. */
    private <T> Map<String, T> porId(String clinicaId, Collection<String> ids, Class<T> tipo, Function<T, String> id, String... campos) {
        Map<String, T> porId = new HashMap<>();
        for (List<String> lote : lotes(ids)) {
            Query q = Query.query(Criteria.where("id").in(lote).and("clinicaId").is(clinicaId));
            q.fields().include(campos);
            mongoTemplate.find(q, tipo).forEach(t -> porId.put(id.apply(t), t));
        }
        return porId;
    }

    private List<Document> agregar(Class<?> tipo, List<Document> pipeline) {
        List<Document> linhas = new ArrayList<>();
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(tipo)).aggregate(pipeline).into(linhas);
        return linhas;
    }

    static <T> List<List<T>> lotes(Collection<T> todos) {
        List<T> lista = new ArrayList<>(todos);
        List<List<T>> lotes = new ArrayList<>();
        for (int i = 0; i < lista.size(); i += LOTE) {
            lotes.add(lista.subList(i, Math.min(lista.size(), i + LOTE)));
        }
        return lotes;
    }

    private static long nulo(Long valor) {
        return valor == null ? 0 : valor;
    }

    static String vazioComoNulo(String texto) {
        return texto == null || texto.isBlank() ? null : texto;
    }
}
