package com.example.demo.service;

import com.example.demo.dto.RelatorioDTOs.ACreditar;
import com.example.demo.dto.RelatorioDTOs.Agenda;
import com.example.demo.dto.RelatorioDTOs.Demonstrativo;
import com.example.demo.dto.RelatorioDTOs.Despesa;
import com.example.demo.dto.RelatorioDTOs.Dre;
import com.example.demo.dto.RelatorioDTOs.Estornos;
import com.example.demo.dto.RelatorioDTOs.FaixaAtraso;
import com.example.demo.dto.RelatorioDTOs.Faturamento;
import com.example.demo.dto.RelatorioDTOs.FluxoCaixa;
import com.example.demo.dto.RelatorioDTOs.Inadimplencia;
import com.example.demo.dto.RelatorioDTOs.LinhaDentista;
import com.example.demo.dto.RelatorioDTOs.MesDre;
import com.example.demo.dto.RelatorioDTOs.PaginaTitulos;
import com.example.demo.dto.RelatorioDTOs.Periodo;
import com.example.demo.dto.RelatorioDTOs.PontoFluxo;
import com.example.demo.dto.RelatorioDTOs.PontoReceita;
import com.example.demo.dto.RelatorioDTOs.ProdutividadeDentistas;
import com.example.demo.dto.RelatorioDTOs.Receita;
import com.example.demo.dto.RelatorioDTOs.ReceitaPorForma;
import com.example.demo.dto.RelatorioDTOs.ReceitaPorOrigem;
import com.example.demo.dto.RelatorioDTOs.TaxaInadimplencia;
import com.example.demo.dto.RelatorioDTOs.Titulo;
import com.example.demo.dto.RelatorioDTOs.TotaisAtraso;
import com.example.demo.dto.RelatorioDTOs.TotaisFluxo;
import com.example.demo.dto.RelatorioDTOs.VariacaoAgenda;
import com.example.demo.dto.RelatorioDTOs.VariacaoDre;
import com.example.demo.dto.RelatorioDTOs.VariacaoReceita;
import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.exception.ForaDoPlanoException;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.service.AgregacaoDiariaService.EntradaCaixa;
import com.example.demo.service.AgregacaoDiariaService.Quantia;
import com.example.demo.service.AgregacaoDiariaService.ResumoPagamentos;
import com.example.demo.service.AgregacaoRelatorioService.AgendaDentista;
import com.example.demo.service.AgregacaoRelatorioService.Atraso;
import com.example.demo.service.AgregacaoRelatorioService.CadastroDentista;
import com.example.demo.service.AgregacaoRelatorioService.TituloAberto;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.JanelaProdutividade.Granularidade;
import com.example.demo.util.PeriodoRelatorio;
import com.example.demo.util.PeriodoRelatorio.Ponto;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Collator;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Os relatórios da Fase 1 (docs/contrato-modulo-relatorios.md). O dinheiro recebido segue a regra única do caixa
 * ({@link AgregacaoDiariaService}); a permissão por rota fica no SecurityConfig e a trava de rota por plano no
 * AssinaturaFilter. Aqui ficam a validação, o modo resumido do Start e as contas.
 */
@Service
public class RelatorioService {

    static final String MODO_COMPLETO = "COMPLETO";
    static final String MODO_RESUMIDO = "RESUMIDO";
    private static final Pattern DIA_ISO = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final BigDecimal CEM = BigDecimal.valueOf(100);
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final int MAX_PAGINA = 10_000;
    private static final int MAX_TAMANHO = 100;

    enum Comparacao { NENHUM, ANTERIOR, CUSTOM }

    enum Origem { MANUAL, ASAAS }

    /** Faixas de atraso em dias, contados até hoje. */
    enum Faixa {
        ATE_30("ATE_30", 1, 30), DE_31_A_60("31_60", 31, 60), DE_61_A_90("61_90", 61, 90), MAIS_90("MAIS_90", 91, Integer.MAX_VALUE);

        final String codigo;
        final int minimo;
        final int maximo;

        Faixa(String codigo, int minimo, int maximo) {
            this.codigo = codigo;
            this.minimo = minimo;
            this.maximo = maximo;
        }

        static Faixa de(long dias) {
            return Arrays.stream(values()).filter(f -> dias >= f.minimo && dias <= f.maximo).findFirst().orElse(ATE_30);
        }
    }

    private final AgregacaoDiariaService caixa;
    private final AgregacaoRelatorioService agregacao;
    private final PlanoLimiteService planos;
    private final DentistaRepository dentistaRepository;

    /** Só o instante importa: "hoje" e "agora" são sempre de São Paulo. Trocável nos testes. */
    private Clock relogio = Clock.systemUTC();

    public RelatorioService(AgregacaoDiariaService caixa, AgregacaoRelatorioService agregacao, PlanoLimiteService planos,
                            DentistaRepository dentistaRepository) {
        this.caixa = caixa;
        this.agregacao = agregacao;
        this.planos = planos;
        this.dentistaRepository = dentistaRepository;
    }

    // ───────────── produtividade por dentista ─────────────

    public ProdutividadeDentistas produtividadeDentistas(String de, String ate, String comparar, String compDe, String compAte,
                                                         String dentistaId) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        Comparacao comparacao = opcao(comparar, "comparar", Comparacao.NENHUM, Comparacao.values());
        PeriodoRelatorio periodo = periodo(de, ate, hoje, false);
        PeriodoRelatorio anterior = comparado(comparacao, periodo, compDe, compAte, false);
        String dentista = dentistaDaClinica(dentistaId, clinicaId);

        LocalDateTime agora = LocalDateTime.now(relogio.withZone(FusoBrasil.ZONA)).truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
        List<AgendaDentista> atual = agregacao.contarAgendaPorDentista(clinicaId, periodo.de(), periodo.ate(), agora, dentista);
        List<AgendaDentista> antes = anterior == null ? null
                : agregacao.contarAgendaPorDentista(clinicaId, anterior.de(), anterior.ate(), agora, dentista);

        Map<String, CadastroDentista> cadastros = agregacao.dentistas(clinicaId);
        Set<String> ids = new LinkedHashSet<>();
        if (dentista != null) {
            ids.add(dentista);
        } else {
            cadastros.values().stream().filter(CadastroDentista::ativo).forEach(c -> ids.add(c.id()));
            atual.forEach(l -> ids.add(l.dentistaId()));
            if (antes != null) {
                antes.forEach(l -> ids.add(l.dentistaId()));
            }
        }

        List<LinhaDentista> linhas = new ArrayList<>();
        for (String id : ids) {
            Agenda a = agenda(atual, id, true);
            Agenda b = antes == null ? null : agenda(antes, id, true);
            CadastroDentista cadastro = id == null ? null : cadastros.get(id);
            linhas.add(new LinhaDentista(id, cadastro == null ? null : cadastro.nome(), cadastro != null && cadastro.ativo(),
                    a, b, variacao(a, b)));
        }
        Collator alfabetica = Collator.getInstance(Locale.forLanguageTag("pt-BR"));
        linhas.sort(Comparator.comparingLong((LinhaDentista l) -> l.atual().realizadas()).reversed()
                .thenComparing(LinhaDentista::nome, Comparator.nullsLast(alfabetica))
                .thenComparing(LinhaDentista::dentistaId, Comparator.nullsLast(Comparator.naturalOrder())));

        Agenda totais = agenda(atual, null, false);
        Agenda totaisAntes = antes == null ? null : agenda(antes, null, false);
        return new ProdutividadeDentistas(periodo(periodo), periodo(anterior), totais, totaisAntes, variacao(totais, totaisAntes), linhas);
    }

    /** Soma das linhas de um dentista ({@code filtrar}) ou de todas. Comparecimento só com horários que já passaram. */
    private static Agenda agenda(List<AgendaDentista> linhas, String dentistaId, boolean filtrar) {
        long realizadas = 0, faltas = 0, canceladas = 0, emAberto = 0, realizadasPassadas = 0, faltasPassadas = 0;
        Set<Object> pacientes = new HashSet<>();
        for (AgendaDentista l : linhas) {
            if (filtrar && !Objects.equals(l.dentistaId(), dentistaId)) {
                continue;
            }
            // A agregação só traz pacientes das consultas realizadas
            pacientes.addAll(l.pacientes());
            switch (l.status()) {
                case REALIZADO -> {
                    realizadas += l.total();
                    realizadasPassadas += l.passado() ? l.total() : 0;
                }
                case FALTOU -> {
                    faltas += l.total();
                    faltasPassadas += l.passado() ? l.total() : 0;
                }
                case CANCELADO -> canceladas += l.total();
                default -> emAberto += l.total();
            }
        }
        BigDecimal comparecimento = realizadasPassadas + faltasPassadas == 0 ? null
                : BigDecimal.valueOf(realizadasPassadas).multiply(CEM)
                        .divide(BigDecimal.valueOf(realizadasPassadas + faltasPassadas), 2, RoundingMode.HALF_UP);
        return new Agenda(realizadas + faltas + canceladas + emAberto, realizadas, faltas, canceladas, emAberto, comparecimento,
                pacientes.size());
    }

    private static VariacaoAgenda variacao(Agenda atual, Agenda anterior) {
        if (anterior == null) {
            return null;
        }
        return new VariacaoAgenda(variacao(atual.agendamentos(), anterior.agendamentos()),
                variacao(atual.realizadas(), anterior.realizadas()), variacao(atual.faltas(), anterior.faltas()),
                variacao(atual.canceladas(), anterior.canceladas()), pontos(atual.comparecimento(), anterior.comparecimento()),
                variacao(atual.pacientesAtendidos(), anterior.pacientesAtendidos()));
    }

    private String dentistaDaClinica(String dentistaId, String clinicaId) {
        if (dentistaId == null || dentistaId.isBlank()) {
            return null;
        }
        String id = dentistaId.trim();
        dentistaRepository.findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Dentista não encontrado."));
        return id;
    }

    // ───────────── faturamento ─────────────

    public Faturamento faturamento(String de, String ate, String granularidade, String formaPagamento, String origem,
                                   String comparar, String compDe, String compAte) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        Granularidade g = granularidade(granularidade);
        FormaPagamentoEnum forma = opcao(formaPagamento, "formaPagamento", null, FormaPagamentoEnum.values());
        Origem filtroOrigem = opcao(origem, "origem", null, Origem.values());
        Comparacao comparacao = opcao(comparar, "comparar", Comparacao.NENHUM, Comparacao.values());
        boolean completo = planos.relatoriosAvancados(clinicaId);
        if (!completo && (comparacao == Comparacao.CUSTOM || g == Granularidade.DIA || forma != null || filtroOrigem != null)) {
            throw new ForaDoPlanoException(PlanoLimiteService.MSG_RELATORIOS);
        }
        PeriodoRelatorio periodo = periodo(de, ate, hoje, g == Granularidade.DIA);
        PeriodoRelatorio anterior = comparado(comparacao, periodo, compDe, compAte, g == Granularidade.DIA);
        String o = filtroOrigem == null ? null : filtroOrigem.name();

        List<EntradaCaixa> linhas = caixa.detalharPagamentos(clinicaId, periodo.de(), periodo.ate(), g, forma, o);
        Soma total = Soma.de(linhas);
        Receita totais = total.receita(completo);
        Receita totaisAntes = null;
        if (anterior != null) {
            totaisAntes = Soma.de(caixa.detalharPagamentos(clinicaId, anterior.de(), anterior.ate(), null, forma, o)).receita(completo);
        }

        List<PontoReceita> serie = new ArrayList<>();
        Map<String, Soma> porBucket = agrupar(linhas, EntradaCaixa::bucket);
        for (Ponto p : periodo.pontos(g)) {
            Soma s = porBucket.getOrDefault(p.chave(), new Soma());
            serie.add(new PontoReceita(p.chave(), p.inicio(), p.fim(), completo ? s.bruto : null, completo ? s.taxas() : null,
                    s.liquido, s.recebimentos));
        }

        List<ReceitaPorForma> porForma = null;
        List<ReceitaPorOrigem> porOrigem = null;
        Estornos estornos = null;
        if (completo) {
            porForma = ordenadas(agrupar(linhas, EntradaCaixa::forma)).stream()
                    .map(e -> new ReceitaPorForma(e.getKey(), e.getValue().bruto, e.getValue().taxas(), e.getValue().liquido,
                            e.getValue().recebimentos, percentual(e.getValue().liquido, total.liquido))).toList();
            porOrigem = ordenadas(agrupar(linhas, EntradaCaixa::origem)).stream()
                    .map(e -> new ReceitaPorOrigem(e.getKey(), e.getValue().bruto, e.getValue().taxas(), e.getValue().liquido,
                            e.getValue().recebimentos, percentual(e.getValue().liquido, total.liquido))).toList();
            Quantia[] e = caixa.estornos(clinicaId, periodo.de(), periodo.ate(), forma, o);
            estornos = new Estornos(e[0].quantidade(), e[0].valor(), e[1].quantidade(), e[1].valor());
        }
        return new Faturamento(completo ? MODO_COMPLETO : MODO_RESUMIDO, periodo(periodo), periodo(anterior), g.name(), forma, o,
                totais, totaisAntes, variacao(totais, totaisAntes), serie, porForma, porOrigem, estornos);
    }

    private static VariacaoReceita variacao(Receita atual, Receita anterior) {
        if (anterior == null) {
            return null;
        }
        return new VariacaoReceita(variacao(atual.receitaBruta(), anterior.receitaBruta()), variacao(atual.taxas(), anterior.taxas()),
                variacao(atual.receitaLiquida(), anterior.receitaLiquida()), variacao(atual.recebimentos(), anterior.recebimentos()),
                variacao(atual.pacientesPagantes(), anterior.pacientesPagantes()), variacao(atual.ticketMedio(), anterior.ticketMedio()));
    }

    /** Soma de fatias do caixa; o paciente que aparece em mais de uma conta uma vez. */
    private static final class Soma {
        BigDecimal bruto = ZERO;
        BigDecimal liquido = ZERO;
        long recebimentos;
        final Set<Object> pacientes = new HashSet<>();

        static Soma de(List<EntradaCaixa> linhas) {
            Soma s = new Soma();
            linhas.forEach(s::somar);
            return s;
        }

        void juntar(Soma outra) {
            bruto = bruto.add(outra.bruto);
            liquido = liquido.add(outra.liquido);
            recebimentos += outra.recebimentos;
            pacientes.addAll(outra.pacientes);
        }

        void somar(EntradaCaixa e) {
            bruto = bruto.add(e.bruto());
            liquido = liquido.add(e.liquido());
            recebimentos += e.recebimentos();
            pacientes.addAll(e.pacientes());
        }

        BigDecimal taxas() {
            return bruto.subtract(liquido);
        }

        Receita receita(boolean completo) {
            BigDecimal ticket = pacientes.isEmpty() ? null : liquido.divide(BigDecimal.valueOf(pacientes.size()), 2, RoundingMode.HALF_UP);
            return new Receita(completo ? bruto : null, completo ? taxas() : null, liquido, recebimentos, pacientes.size(), ticket);
        }
    }

    private static <K> Map<K, Soma> agrupar(List<EntradaCaixa> linhas, Function<EntradaCaixa, K> chave) {
        Map<K, Soma> grupos = new HashMap<>();
        linhas.forEach(l -> grupos.computeIfAbsent(chave.apply(l), k -> new Soma()).somar(l));
        return grupos;
    }

    /** Do maior líquido para o menor; empate pelo nome, com o "não informado" por último. */
    private static <K> List<Map.Entry<K, Soma>> ordenadas(Map<K, Soma> grupos) {
        List<Map.Entry<K, Soma>> lista = new ArrayList<>(grupos.entrySet());
        lista.sort(Comparator.comparing((Map.Entry<K, Soma> e) -> e.getValue().liquido).reversed()
                .thenComparing(e -> e.getKey() == null ? null : e.getKey().toString(), Comparator.nullsLast(Comparator.naturalOrder())));
        return lista;
    }

    // ───────────── fluxo de caixa ─────────────

    public FluxoCaixa fluxoCaixa(String de, String ate, String granularidade, String incluirPrevisto) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        Granularidade g = granularidade(granularidade);
        boolean previsto = booleano(incluirPrevisto, "incluirPrevisto", true);
        PeriodoRelatorio periodo = periodo(de, ate, hoje, g == Granularidade.DIA);

        Map<String, ResumoPagamentos> entradas = caixa.resumirPagamentos(clinicaId, periodo.de(), periodo.ate(), g);
        Map<String, Map<CategoriaContaPagarEnum, BigDecimal>> pagas = agregacao.somarPagas(clinicaId, periodo.de(), periodo.ate(), g);
        Map<String, BigDecimal> aReceber = previsto ? agregacao.somarAReceber(clinicaId, periodo.de(), periodo.ate(), g) : Map.of();
        Map<String, BigDecimal> aPagar = previsto ? agregacao.somarAPagar(clinicaId, periodo.de(), periodo.ate(), g) : Map.of();

        BigDecimal totalEntradas = ZERO, totalSaidas = ZERO, totalReceber = ZERO, totalPagar = ZERO;
        List<PontoFluxo> serie = new ArrayList<>();
        for (Ponto p : periodo.pontos(g)) {
            ResumoPagamentos r = entradas.get(p.chave());
            BigDecimal entrada = r == null ? ZERO : r.valor();
            BigDecimal saida = somar(pagas.get(p.chave()));
            BigDecimal receber = aReceber.getOrDefault(p.chave(), ZERO);
            BigDecimal pagar = aPagar.getOrDefault(p.chave(), ZERO);
            totalEntradas = totalEntradas.add(entrada);
            totalSaidas = totalSaidas.add(saida);
            totalReceber = totalReceber.add(receber);
            totalPagar = totalPagar.add(pagar);
            BigDecimal acumulado = totalEntradas.subtract(totalSaidas);
            serie.add(new PontoFluxo(p.chave(), p.inicio(), p.fim(), entrada, saida, entrada.subtract(saida), acumulado,
                    previsto ? receber : null, previsto ? pagar : null,
                    previsto ? acumulado.add(totalReceber).subtract(totalPagar) : null));
        }
        BigDecimal resultado = totalEntradas.subtract(totalSaidas);
        TotaisFluxo totais = new TotaisFluxo(totalEntradas, totalSaidas, resultado, previsto ? totalReceber : null,
                previsto ? totalPagar : null, previsto ? resultado.add(totalReceber).subtract(totalPagar) : null);
        Quantia credito = caixa.aCreditarNoCartao(clinicaId, hoje);
        return new FluxoCaixa(periodo(periodo), g.name(), previsto, totais, new ACreditar(credito.valor(), credito.quantidade()), serie);
    }

    // ───────────── DRE ─────────────

    public Dre dre(String de, String ate, String comparar, String compDe, String compAte) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        Comparacao comparacao = opcao(comparar, "comparar", Comparacao.NENHUM, Comparacao.values());
        PeriodoRelatorio periodo = periodo(de, ate, hoje, false);
        PeriodoRelatorio anterior = comparado(comparacao, periodo, compDe, compAte, false);

        Apuracao apuracao = apurar(clinicaId, periodo);
        Demonstrativo atual = apuracao.total();
        Demonstrativo antes = anterior == null ? null : apurar(clinicaId, anterior).total();
        VariacaoDre variacao = antes == null ? null : new VariacaoDre(variacao(atual.receitaBruta(), antes.receitaBruta()),
                variacao(atual.taxasRecebimento(), antes.taxasRecebimento()), variacao(atual.receitaLiquida(), antes.receitaLiquida()),
                variacao(atual.totalDespesas(), antes.totalDespesas()), variacao(atual.resultado(), antes.resultado()),
                pontos(atual.margem(), antes.margem()));
        return new Dre("CAIXA", periodo(periodo), periodo(anterior), atual, antes, variacao, apuracao.meses());
    }

    private record Apuracao(Demonstrativo total, List<MesDre> meses) {}

    /** Uma consulta de receita e uma de despesas, por mês; o total do período é a soma dos meses, sem consultar de novo. */
    private Apuracao apurar(String clinicaId, PeriodoRelatorio periodo) {
        Map<String, Soma> receitaPorMes = agrupar(caixa.detalharPagamentos(clinicaId, periodo.de(), periodo.ate(), Granularidade.MES,
                null, null), EntradaCaixa::bucket);
        Map<String, Map<CategoriaContaPagarEnum, BigDecimal>> despesasPorMes =
                agregacao.somarPagas(clinicaId, periodo.de(), periodo.ate(), Granularidade.MES);
        Soma receita = new Soma();
        Map<CategoriaContaPagarEnum, BigDecimal> pagas = new EnumMap<>(CategoriaContaPagarEnum.class);
        List<MesDre> meses = new ArrayList<>();
        for (Ponto p : periodo.pontos(Granularidade.MES)) {
            Soma r = receitaPorMes.getOrDefault(p.chave(), new Soma());
            Map<CategoriaContaPagarEnum, BigDecimal> doMes = despesasPorMes.getOrDefault(p.chave(), Map.of());
            receita.juntar(r);
            doMes.forEach((categoria, valor) -> pagas.merge(categoria, valor, BigDecimal::add));
            BigDecimal despesas = somar(doMes);
            BigDecimal resultado = r.liquido.subtract(despesas);
            meses.add(new MesDre(p.chave(), p.inicio(), p.fim(), r.bruto, r.taxas(), r.liquido, despesas, resultado,
                    percentual(resultado, r.liquido)));
        }
        return new Apuracao(demonstrativo(receita, pagas), meses);
    }

    private static Demonstrativo demonstrativo(Soma receita, Map<CategoriaContaPagarEnum, BigDecimal> pagas) {
        List<Despesa> despesas = new ArrayList<>();
        for (CategoriaContaPagarEnum categoria : ordemDre()) {
            BigDecimal valor = pagas.getOrDefault(categoria, ZERO);
            despesas.add(new Despesa(categoria, valor, percentual(valor, receita.liquido)));
        }
        BigDecimal total = somar(pagas);
        BigDecimal resultado = receita.liquido.subtract(total);
        return new Demonstrativo(receita.bruto, receita.taxas(), receita.liquido, despesas, total, resultado,
                percentual(resultado, receita.liquido));
    }

    /** Ordem das despesas no DRE: custos da operação primeiro, OUTRO por último. */
    static List<CategoriaContaPagarEnum> ordemDre() {
        return List.of(CategoriaContaPagarEnum.MATERIAL_ODONTOLOGICO, CategoriaContaPagarEnum.EQUIPAMENTO,
                CategoriaContaPagarEnum.SALARIO, CategoriaContaPagarEnum.COMISSAO, CategoriaContaPagarEnum.ALUGUEL, CategoriaContaPagarEnum.AGUA,
                CategoriaContaPagarEnum.LUZ, CategoriaContaPagarEnum.INTERNET, CategoriaContaPagarEnum.MANUTENCAO,
                CategoriaContaPagarEnum.IMPOSTO, CategoriaContaPagarEnum.OUTRO);
    }

    // ───────────── inadimplência ─────────────

    public Inadimplencia inadimplencia(String ate, String faixaTexto, Integer pagina, Integer tamanho) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        Faixa faixa = faixa(faixaTexto);
        int numeroPagina = pagina(pagina);
        int tamanhoPagina = tamanho(tamanho);
        boolean completo = planos.relatoriosAvancados(clinicaId);
        if (!completo && faixa != null) {
            throw new ForaDoPlanoException(PlanoLimiteService.MSG_RELATORIOS);
        }
        LocalDate corte = ate == null || ate.isBlank() ? hoje : data(ate, "ate");
        if (corte.isAfter(hoje)) {
            throw new CampoInvalidoException("ate", "A data de corte não pode ser depois de hoje.");
        }
        // Em atraso: vencida antes de hoje e até a data de corte
        LocalDate venceAntesDe = corte.plusDays(1).isBefore(hoje) ? corte.plusDays(1) : hoje;

        Map<String, Atraso> porFaixa = agregacao.emAtrasoPorFaixa(clinicaId, venceAntesDe, hoje);
        BigDecimal valor = ZERO;
        long titulos = 0;
        Set<Object> pacientes = new HashSet<>();
        // Faixas e taxa são do modo completo: no resumido nem são montadas
        List<FaixaAtraso> faixas = completo ? new ArrayList<>() : null;
        for (Faixa f : Faixa.values()) {
            Atraso a = porFaixa.get(f.codigo);
            if (a != null) {
                valor = valor.add(a.valor());
                titulos += a.titulos();
                pacientes.addAll(a.pacientes());
            }
            if (faixas != null) {
                faixas.add(new FaixaAtraso(f.codigo, a == null ? ZERO : a.valor(), a == null ? 0 : a.titulos()));
            }
        }
        // Mesmo critério do valor em atraso: vencidas antes de hoje e até a data de corte
        TaxaInadimplencia taxa = null;
        if (completo) {
            BigDecimal vencido = agregacao.valorVencido(clinicaId, venceAntesDe);
            taxa = new TaxaInadimplencia(percentual(valor, vencido), vencido);
        }

        LocalDate venceDe = null;
        LocalDate antesDe = venceAntesDe;
        long totalItens = titulos;
        if (faixa != null) {
            venceDe = faixa.maximo == Integer.MAX_VALUE ? null : hoje.minusDays(faixa.maximo);
            LocalDate fimDaFaixa = hoje.minusDays(faixa.minimo - 1L);
            antesDe = fimDaFaixa.isBefore(venceAntesDe) ? fimDaFaixa : venceAntesDe;
            Atraso a = porFaixa.get(faixa.codigo);
            totalItens = a == null ? 0 : a.titulos();
        }
        List<TituloAberto> pagina1 = agregacao.titulosEmAtraso(clinicaId, venceDe, antesDe, (long) numeroPagina * tamanhoPagina, tamanhoPagina);
        Map<String, String> nomes = agregacao.nomesPacientes(clinicaId, pagina1.stream().map(TituloAberto::pacienteId).collect(Collectors.toSet()));
        List<Titulo> itens = new ArrayList<>();
        for (TituloAberto t : pagina1) {
            long dias = ChronoUnit.DAYS.between(t.dataVencimento(), hoje);
            itens.add(new Titulo(t.contaId(), t.pacienteId(), nomes.get(t.pacienteId()), t.parcelaAtual(), t.numeroParcelas(),
                    t.dataVencimento(), dias, completo ? Faixa.de(dias).codigo : null, t.valorTotal(), t.valorPago(), t.saldo()));
        }
        long totalPaginas = (totalItens + tamanhoPagina - 1) / tamanhoPagina;

        return new Inadimplencia(completo ? MODO_COMPLETO : MODO_RESUMIDO, hoje, corte, new TotaisAtraso(valor, titulos, pacientes.size()),
                taxa, faixas,
                faixa == null ? "TODAS" : faixa.codigo,
                new PaginaTitulos(itens, numeroPagina, tamanhoPagina, totalItens, totalPaginas));
    }

    private static Faixa faixa(String texto) {
        if (texto == null || texto.isBlank() || "TODAS".equalsIgnoreCase(texto.trim())) {
            return null;
        }
        String valor = texto.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(Faixa.values()).filter(f -> f.codigo.equals(valor)).findFirst()
                .orElseThrow(() -> new CampoInvalidoException("faixa", "Valor inválido. Use um de: TODAS, ATE_30, 31_60, 61_90, MAIS_90."));
    }

    // ───────────── período, opções e contas ─────────────

    /** Sem {@code de} e {@code ate}: o mês de hoje inteiro. */
    static PeriodoRelatorio periodo(String de, String ate, LocalDate hoje, boolean diario) {
        boolean semDe = de == null || de.isBlank();
        boolean semAte = ate == null || ate.isBlank();
        if (semDe && semAte) {
            return PeriodoRelatorio.mesDe(hoje);
        }
        String msg = "Informe a data inicial e a data final.";
        if (semDe || semAte) {
            throw new CampoInvalidoException(semDe ? "de" : "ate", msg);
        }
        return limitado(new PeriodoRelatorio(data(de, "de"), data(ate, "ate")), "ate", diario);
    }

    private static PeriodoRelatorio comparado(Comparacao comparacao, PeriodoRelatorio periodo, String compDe, String compAte,
                                              boolean diario) {
        return switch (comparacao) {
            case NENHUM -> null;
            case ANTERIOR -> periodo.anterior();
            case CUSTOM -> {
                boolean semDe = compDe == null || compDe.isBlank();
                boolean semAte = compAte == null || compAte.isBlank();
                if (semDe || semAte) {
                    throw new CampoInvalidoException(semDe ? "compDe" : "compAte", "Informe o período de comparação.");
                }
                yield limitado(new PeriodoRelatorio(data(compDe, "compDe"), data(compAte, "compAte")), "compAte", diario);
            }
        };
    }

    private static PeriodoRelatorio limitado(PeriodoRelatorio periodo, String campoAte, boolean diario) {
        if (periodo.ate().isBefore(periodo.de())) {
            throw new CampoInvalidoException(campoAte, "A data final não pode ser antes da inicial.");
        }
        if (diario && periodo.dias() > PeriodoRelatorio.MAX_DIAS) {
            throw new CampoInvalidoException(campoAte, "O período diário vai até 731 dias. Use um período menor ou a visão mensal.");
        }
        if (periodo.meses() > PeriodoRelatorio.MAX_MESES) {
            throw new CampoInvalidoException(campoAte, "O período vai até 60 meses. Escolha um período menor.");
        }
        return periodo;
    }

    static LocalDate data(String texto, String campo) {
        String valor = texto.trim();
        String mensagem = "Data inválida. Use o formato AAAA-MM-DD.";
        if (!DIA_ISO.matcher(valor).matches()) {
            throw new CampoInvalidoException(campo, mensagem);
        }
        try {
            LocalDate data = LocalDate.parse(valor);
            if (data.getYear() < 1900 || data.getYear() > 2200) {
                throw new CampoInvalidoException(campo, mensagem);
            }
            return data;
        } catch (DateTimeParseException e) {
            throw new CampoInvalidoException(campo, mensagem);
        }
    }

    private static Granularidade granularidade(String texto) {
        return opcao(texto, "granularidade", Granularidade.MES, Granularidade.DIA, Granularidade.MES);
    }

    @SafeVarargs
    static <E extends Enum<E>> E opcao(String texto, String campo, E padrao, E... permitidos) {
        if (texto == null || texto.isBlank()) {
            return padrao;
        }
        String valor = texto.trim().toUpperCase(Locale.ROOT);
        for (E e : permitidos) {
            if (e.name().equals(valor)) {
                return e;
            }
        }
        throw new CampoInvalidoException(campo, "Valor inválido. Use um de: "
                + Arrays.stream(permitidos).map(Enum::name).collect(Collectors.joining(", ")) + ".");
    }

    private static boolean booleano(String texto, String campo, boolean padrao) {
        if (texto == null || texto.isBlank()) {
            return padrao;
        }
        return switch (texto.trim().toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new CampoInvalidoException(campo, "Valor inválido. Use true ou false.");
        };
    }

    /** Página pedida (padrão 0), de 0 a 10000. */
    static int pagina(Integer pagina) {
        int numero = pagina == null ? 0 : pagina;
        if (numero < 0 || numero > MAX_PAGINA) {
            throw new CampoInvalidoException("pagina", "A página vai de 0 a 10000.");
        }
        return numero;
    }

    /** Tamanho da página (padrão 20), de 1 a 100. */
    static int tamanho(Integer tamanho) {
        int numero = tamanho == null ? 20 : tamanho;
        if (numero < 1 || numero > MAX_TAMANHO) {
            throw new CampoInvalidoException("tamanho", "O tamanho da página vai de 1 a 100.");
        }
        return numero;
    }

    static Periodo periodo(PeriodoRelatorio p) {
        return p == null ? null : new Periodo(p.de(), p.ate());
    }

    private static BigDecimal somar(Map<CategoriaContaPagarEnum, BigDecimal> valores) {
        return valores == null ? ZERO : valores.values().stream().reduce(ZERO, BigDecimal::add);
    }

    /** parte / base × 100, com 2 casas; {@code null} quando a base é zero. */
    static BigDecimal percentual(BigDecimal parte, BigDecimal base) {
        return base.signum() == 0 ? null : parte.multiply(CEM).divide(base, 2, RoundingMode.HALF_UP);
    }

    /** Variação em porcentagem sobre o anterior, 1 casa; {@code null} sem um dos lados ou com o anterior zero ou negativo. */
    static BigDecimal variacao(Number atual, Number anterior) {
        if (atual == null || anterior == null) {
            return null;
        }
        BigDecimal a = new BigDecimal(atual.toString());
        BigDecimal b = new BigDecimal(anterior.toString());
        return b.signum() <= 0 ? null : a.subtract(b).multiply(CEM).divide(b, 1, RoundingMode.HALF_UP);
    }

    /** Diferença em pontos percentuais, 1 casa; {@code null} sem um dos lados. */
    static BigDecimal pontos(BigDecimal atual, BigDecimal anterior) {
        return atual == null || anterior == null ? null : atual.subtract(anterior).setScale(1, RoundingMode.HALF_UP);
    }
}
