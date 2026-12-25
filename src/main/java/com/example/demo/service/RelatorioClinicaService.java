package com.example.demo.service;

import com.example.demo.dto.RelatorioDTOs.CanalOrigem;
import com.example.demo.dto.RelatorioDTOs.CategoriaEstoque;
import com.example.demo.dto.RelatorioDTOs.FaixaValidade;
import com.example.demo.dto.RelatorioDTOs.ItemEstoque;
import com.example.demo.dto.RelatorioDTOs.LinhaProcedimento;
import com.example.demo.dto.RelatorioDTOs.ListaItensEstoque;
import com.example.demo.dto.RelatorioDTOs.OrigemPacientes;
import com.example.demo.dto.RelatorioDTOs.PacienteInativo;
import com.example.demo.dto.RelatorioDTOs.PaginaInativos;
import com.example.demo.dto.RelatorioDTOs.Procedimentos;
import com.example.demo.dto.RelatorioDTOs.QuantidadeStatus;
import com.example.demo.dto.RelatorioDTOs.RelatorioEstoque;
import com.example.demo.dto.RelatorioDTOs.Retencao;
import com.example.demo.dto.RelatorioDTOs.TotaisEstoque;
import com.example.demo.dto.RelatorioDTOs.TotaisOrigem;
import com.example.demo.dto.RelatorioDTOs.TotaisProcedimentos;
import com.example.demo.dto.RelatorioDTOs.TotaisRetencao;
import com.example.demo.enums.CategoriaEstoqueEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.Estoque;
import com.example.demo.model.Paciente;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.service.AgregacaoRelatorioService.Concluidos;
import com.example.demo.service.AgregacaoRelatorioService.Inativo;
import com.example.demo.service.AgregacaoRelatorioService.Inativos;
import com.example.demo.service.AgregacaoRelatorioService.NovoPaciente;
import com.example.demo.service.AgregacaoRelatorioService.Orcados;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.PeriodoRelatorio;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Collator;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.example.demo.service.RelatorioService.pagina;
import static com.example.demo.service.RelatorioService.percentual;
import static com.example.demo.service.RelatorioService.periodo;
import static com.example.demo.service.RelatorioService.tamanho;

/**
 * Os relatórios da Fase 2 (docs/contrato-modulo-relatorios.md, seções 8 a 11): procedimentos, retenção, origem de
 * pacientes e estoque. Permissão por rota no SecurityConfig e trava de plano no AssinaturaFilter, como na Fase 1.
 */
@Service
public class RelatorioClinicaService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final String NAO_INFORMADO = "NAO_INFORMADO";
    private static final int MAX_ITENS_ESTOQUE = 200;
    private static final Set<StatusProcedimentoEnum> CONVERTIDOS = Set.of(StatusProcedimentoEnum.AGENDADO,
            StatusProcedimentoEnum.EM_ANDAMENTO, StatusProcedimentoEnum.CONCLUIDO);

    enum SemConsultaHa {
        MESES_6(6), MESES_12(12);

        final int meses;

        SemConsultaHa(int meses) {
            this.meses = meses;
        }
    }

    /** Validade em dias contados a partir de hoje, sem sobreposição. */
    enum FaixaValidadeEstoque {
        VENCIDO("VENCIDO", Long.MIN_VALUE, -1), ATE_30("ATE_30", 0, 30), DE_31_A_60("31_60", 31, 60), DE_61_A_90("61_90", 61, 90);

        final String codigo;
        final long minimo;
        final long maximo;

        FaixaValidadeEstoque(String codigo, long minimo, long maximo) {
            this.codigo = codigo;
            this.minimo = minimo;
            this.maximo = maximo;
        }

        static FaixaValidadeEstoque de(long dias) {
            for (FaixaValidadeEstoque f : values()) {
                if (dias >= f.minimo && dias <= f.maximo) {
                    return f;
                }
            }
            return null;
        }
    }

    private final AgregacaoRelatorioService agregacao;
    private final AgregacaoDiariaService caixa;

    /** Só o instante importa: "hoje" é sempre de São Paulo. Trocável nos testes. */
    private Clock relogio = Clock.systemUTC();

    public RelatorioClinicaService(AgregacaoRelatorioService agregacao, AgregacaoDiariaService caixa) {
        this.agregacao = agregacao;
        this.caixa = caixa;
    }

    // ───────────── procedimentos ─────────────

    public Procedimentos procedimentos(String de, String ate) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        PeriodoRelatorio periodo = periodo(de, ate, FusoBrasil.hoje(relogio), false);

        Map<NomeProcedimentoEnum, Linha> porTipo = new HashMap<>();
        Linha total = new Linha();
        Map<StatusProcedimentoEnum, Long> porStatus = new EnumMap<>(StatusProcedimentoEnum.class);
        long semData = 0;
        long aprovadosSemAgenda = 0;
        List<Orcados> orcados = new ArrayList<>(agregacao.procedimentosOrcados(clinicaId, periodo.de(), periodo.ate()));
        orcados.addAll(agregacao.itensNaoAprovados(clinicaId, periodo.de(), periodo.ate()));
        for (Orcados o : orcados) {
            Linha linha = porTipo.computeIfAbsent(o.procedimento(), k -> new Linha());
            linha.orcado(o.quantidade(), o.valor());
            total.orcado(o.quantidade(), o.valor());
            if (CONVERTIDOS.contains(o.status())) {
                linha.converteu(o.quantidade(), o.valor());
                total.converteu(o.quantidade(), o.valor());
            } else if (o.status() == StatusProcedimentoEnum.ORCADO) {
                // Aprovado no orçamento e ainda sem consulta: já é uma conversão
                linha.converteu(o.aprovados(), o.valorAprovado());
                total.converteu(o.aprovados(), o.valorAprovado());
                aprovadosSemAgenda += o.aprovados();
            }
            porStatus.merge(o.status(), o.quantidade(), Long::sum);
            semData += o.concluidosSemData();
        }
        for (Concluidos c : agregacao.procedimentosConcluidos(clinicaId, periodo.de(), periodo.ate())) {
            porTipo.computeIfAbsent(c.procedimento(), k -> new Linha()).concluido(c.quantidade(), c.valor());
            total.concluido(c.quantidade(), c.valor());
        }

        List<QuantidadeStatus> status = new ArrayList<>();
        for (StatusProcedimentoEnum s : StatusProcedimentoEnum.values()) {
            status.add(new QuantidadeStatus(s, porStatus.getOrDefault(s, 0L)));
        }
        List<LinhaProcedimento> linhas = new ArrayList<>();
        porTipo.forEach((tipo, l) -> linhas.add(new LinhaProcedimento(tipo, l.orcamentos, l.valorOrcado, l.convertidos,
                l.valorConvertido, l.taxa(), l.concluidos, l.valorConcluido)));
        linhas.sort(Comparator.comparingLong(LinhaProcedimento::orcamentos).reversed()
                .thenComparing(LinhaProcedimento::valorOrcado, Comparator.reverseOrder())
                .thenComparing(Comparator.comparingLong(LinhaProcedimento::concluidos).reversed())
                .thenComparing(LinhaProcedimento::valorConcluido, Comparator.reverseOrder())
                .thenComparing(l -> l.procedimento() == null ? "~" : l.procedimento().name()));
        return new Procedimentos(periodo(periodo), new TotaisProcedimentos(total.orcamentos, total.valorOrcado, total.convertidos,
                total.valorConvertido, total.taxa(), total.concluidos, total.valorConcluido, semData, aprovadosSemAgenda, status), linhas);
    }

    private static final class Linha {
        long orcamentos;
        BigDecimal valorOrcado = ZERO;
        long convertidos;
        BigDecimal valorConvertido = ZERO;
        long concluidos;
        BigDecimal valorConcluido = ZERO;

        void orcado(long quantidade, BigDecimal valor) {
            orcamentos += quantidade;
            valorOrcado = valorOrcado.add(valor);
        }

        void converteu(long quantidade, BigDecimal valor) {
            convertidos += quantidade;
            valorConvertido = valorConvertido.add(valor);
        }

        void concluido(long quantidade, BigDecimal valor) {
            concluidos += quantidade;
            valorConcluido = valorConcluido.add(valor);
        }

        BigDecimal taxa() {
            return percentual(BigDecimal.valueOf(convertidos), BigDecimal.valueOf(orcamentos));
        }
    }

    // ───────────── retenção ─────────────

    public Retencao retencao(String de, String ate, String semConsultaHa, Integer pagina, Integer tamanho) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        PeriodoRelatorio periodo = periodo(de, ate, hoje, false);
        SemConsultaHa limite = semConsultaHa(semConsultaHa);
        int numeroPagina = pagina(pagina);
        int tamanhoPagina = tamanho(tamanho);

        var atendimentos = agregacao.atendimentos(clinicaId, periodo.de(), periodo.ate());
        TotaisRetencao totais = new TotaisRetencao(atendimentos.pacientes(), atendimentos.consultas(), atendimentos.comRetorno(),
                percentual(BigDecimal.valueOf(atendimentos.comRetorno()), BigDecimal.valueOf(atendimentos.pacientes())));

        LocalDate desde = hoje.minusMonths(limite.meses);
        Inativos inativos = agregacao.inativos(clinicaId, desde, hoje, agregacao.pacientesInativados(clinicaId),
                (long) numeroPagina * tamanhoPagina, tamanhoPagina);
        Map<String, String> nomes = agregacao.nomesPacientes(clinicaId,
                inativos.itens().stream().map(Inativo::pacienteId).collect(Collectors.toSet()));
        List<PacienteInativo> itens = new ArrayList<>();
        for (Inativo i : inativos.itens()) {
            itens.add(new PacienteInativo(i.pacienteId(), nomes.get(i.pacienteId()), i.ultimaConsulta(),
                    ChronoUnit.DAYS.between(i.ultimaConsulta(), hoje), i.consultas()));
        }
        long totalPaginas = (inativos.total() + tamanhoPagina - 1) / tamanhoPagina;
        return new Retencao(periodo(periodo), hoje, limite.meses, desde, totais,
                new PaginaInativos(itens, numeroPagina, tamanhoPagina, inativos.total(), totalPaginas));
    }

    private static SemConsultaHa semConsultaHa(String texto) {
        if (texto == null || texto.isBlank()) {
            return SemConsultaHa.MESES_6;
        }
        return switch (texto.trim()) {
            case "6" -> SemConsultaHa.MESES_6;
            case "12" -> SemConsultaHa.MESES_12;
            default -> throw new CampoInvalidoException("semConsultaHa", "Valor inválido. Use 6 ou 12.");
        };
    }

    // ───────────── origem de pacientes ─────────────

    public OrigemPacientes origemPacientes(String de, String ate) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        PeriodoRelatorio periodo = periodo(de, ate, FusoBrasil.hoje(relogio), false);
        boolean receitaVisivel = AuthContextHelper.currentUser().permissoesEfetivas().contains(PermissaoEnum.AUDITORIA_FINANCEIRA);

        Map<String, Canal> canais = new LinkedHashMap<>();
        for (Paciente.ComoConheceu c : Paciente.ComoConheceu.values()) {
            canais.put(c.name(), new Canal());
        }
        canais.put(NAO_INFORMADO, new Canal());

        List<NovoPaciente> novos = agregacao.novosPacientes(clinicaId, periodo.de(), periodo.ate());
        Set<String> idsNovos = new HashSet<>();
        for (NovoPaciente n : novos) {
            canais.get(canal(n.canal())).novos++;
            idsNovos.add(n.id());
        }

        BigDecimal receitaTotal = ZERO;
        BigDecimal receitaNovos = ZERO;
        long pagantes = 0;
        if (receitaVisivel) {
            Map<String, BigDecimal> receita = caixa.receitaPorPaciente(clinicaId, periodo.de(), periodo.ate());
            Map<String, String> canalDoPaciente = agregacao.canais(clinicaId, receita.keySet());
            for (Map.Entry<String, BigDecimal> e : receita.entrySet()) {
                // Conta sem paciente ou com cadastro que não existe mais: não informado
                Canal c = canais.get(canalDoPaciente.containsKey(e.getKey()) ? canal(canalDoPaciente.get(e.getKey())) : NAO_INFORMADO);
                c.receita = c.receita.add(e.getValue());
                receitaTotal = receitaTotal.add(e.getValue());
                if (e.getKey() != null) {
                    c.pagantes++;
                    pagantes++;
                }
                if (idsNovos.contains(e.getKey())) {
                    c.receitaNovos = c.receitaNovos.add(e.getValue());
                    receitaNovos = receitaNovos.add(e.getValue());
                }
            }
        }

        List<CanalOrigem> lista = new ArrayList<>();
        BigDecimal totalNovos = BigDecimal.valueOf(novos.size());
        for (Map.Entry<String, Canal> e : canais.entrySet()) {
            Canal c = e.getValue();
            lista.add(new CanalOrigem(e.getKey(), c.novos, percentual(BigDecimal.valueOf(c.novos), totalNovos),
                    receitaVisivel ? c.pagantes : null, receitaVisivel ? c.receita : null, receitaVisivel ? c.receitaNovos : null,
                    receitaVisivel ? percentual(c.receita, receitaTotal) : null));
        }
        TotaisOrigem totais = new TotaisOrigem(novos.size(), receitaVisivel ? pagantes : null, receitaVisivel ? receitaTotal : null,
                receitaVisivel ? receitaNovos : null);
        return new OrigemPacientes(periodo(periodo), receitaVisivel, totais, lista);
    }

    /** Valor gravado de "Como conheceu"; vazio ou fora do cadastro atual conta como não informado. */
    private static String canal(String gravado) {
        if (gravado != null) {
            for (Paciente.ComoConheceu c : Paciente.ComoConheceu.values()) {
                if (c.name().equals(gravado)) {
                    return gravado;
                }
            }
        }
        return NAO_INFORMADO;
    }

    private static final class Canal {
        long novos;
        long pagantes;
        BigDecimal receita = ZERO;
        BigDecimal receitaNovos = ZERO;
    }

    // ───────────── estoque ─────────────

    public RelatorioEstoque estoque() {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate hoje = FusoBrasil.hoje(relogio);

        Map<CategoriaEstoqueEnum, long[]> itensPorCategoria = new EnumMap<>(CategoriaEstoqueEnum.class);
        Map<CategoriaEstoqueEnum, BigDecimal> valorPorCategoria = new EnumMap<>(CategoriaEstoqueEnum.class);
        Map<FaixaValidadeEstoque, long[]> itensPorFaixa = new EnumMap<>(FaixaValidadeEstoque.class);
        Map<FaixaValidadeEstoque, BigDecimal> valorPorFaixa = new EnumMap<>(FaixaValidadeEstoque.class);
        List<ItemEstoque> abaixo = new ArrayList<>();
        List<ItemEstoque> vencendo = new ArrayList<>();
        BigDecimal valorTotal = ZERO;
        List<Estoque> itens = agregacao.itensEstoque(clinicaId);
        for (Estoque e : itens) {
            CategoriaEstoqueEnum categoria = e.getCategoria() == null ? CategoriaEstoqueEnum.OUTRO : e.getCategoria();
            BigDecimal valor = valorImobilizado(e);
            Long dias = e.getDataValidade() == null ? null : ChronoUnit.DAYS.between(hoje, e.getDataValidade());
            ItemEstoque item = new ItemEstoque(e.getId(), e.getNomeMaterial(), categoria, e.getQuantidadeAtual(),
                    e.getQuantidadeMinima(), e.getUnidadeMedida(), e.getDataValidade(), dias, valor);

            valorTotal = valorTotal.add(valor);
            itensPorCategoria.computeIfAbsent(categoria, k -> new long[1])[0]++;
            valorPorCategoria.merge(categoria, valor, BigDecimal::add);
            if (quantidade(e.getQuantidadeAtual()) <= quantidade(e.getQuantidadeMinima())) {
                abaixo.add(item);
            }
            FaixaValidadeEstoque faixa = dias == null ? null : FaixaValidadeEstoque.de(dias);
            if (faixa != null) {
                itensPorFaixa.computeIfAbsent(faixa, k -> new long[1])[0]++;
                valorPorFaixa.merge(faixa, valor, BigDecimal::add);
                vencendo.add(item);
            }
        }

        List<CategoriaEstoque> porCategoria = new ArrayList<>();
        for (CategoriaEstoqueEnum c : CategoriaEstoqueEnum.values()) {
            BigDecimal valor = valorPorCategoria.getOrDefault(c, ZERO);
            porCategoria.add(new CategoriaEstoque(c, itensPorCategoria.getOrDefault(c, new long[1])[0], valor, percentual(valor, valorTotal)));
        }
        List<FaixaValidade> validade = new ArrayList<>();
        long aVencer = 0;
        for (FaixaValidadeEstoque f : FaixaValidadeEstoque.values()) {
            long quantos = itensPorFaixa.getOrDefault(f, new long[1])[0];
            validade.add(new FaixaValidade(f.codigo, quantos, valorPorFaixa.getOrDefault(f, ZERO)));
            if (f != FaixaValidadeEstoque.VENCIDO) {
                aVencer += quantos;
            }
        }
        Comparator<ItemEstoque> peloNome = peloNome();
        abaixo.sort(Comparator.comparing(RelatorioClinicaService::proporcao).thenComparing(peloNome));
        vencendo.sort(Comparator.comparing(ItemEstoque::dataValidade).thenComparing(peloNome));
        TotaisEstoque totais = new TotaisEstoque(itens.size(), valorTotal, abaixo.size(),
                itensPorFaixa.getOrDefault(FaixaValidadeEstoque.VENCIDO, new long[1])[0], aVencer);
        return new RelatorioEstoque(hoje, totais, porCategoria, validade, lista(abaixo), lista(vencendo));
    }

    /**
     * Quantidade atual (negativa ou nula: zero) × valor de compra por unidade (nulo ou negativo: zero). O valor de compra
     * vai a centavos pela forma decimal, meio para cima (1,005 vira 1,01), antes de multiplicar.
     */
    static BigDecimal valorImobilizado(Estoque e) {
        long unidades = Math.max(0, quantidade(e.getQuantidadeAtual()));
        Double valorCompra = e.getValorCompra();
        if (valorCompra == null || !Double.isFinite(valorCompra) || valorCompra <= 0 || unidades == 0) {
            return ZERO;
        }
        return BigDecimal.valueOf(valorCompra).setScale(2, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(unidades));
    }

    private static int quantidade(Integer valor) {
        return valor == null ? 0 : valor;
    }

    /**
     * Quanto resta do mínimo: atual ÷ mínimo (atual nulo conta zero). Sem mínimo (zero ou nulo) a proporção é zero: o item
     * só entra na lista com o estoque zerado ou negativo, e empata com os zerados que têm mínimo.
     */
    static BigDecimal proporcao(ItemEstoque item) {
        int minimo = quantidade(item.quantidadeMinima());
        return minimo <= 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(quantidade(item.quantidadeAtual())).divide(BigDecimal.valueOf(minimo), 6, RoundingMode.HALF_UP);
    }

    /**
     * Nome em ordem alfabética do português, sem diferenciar maiúsculas nem acentos; sem nome por último; depois o id. Um
     * Collator por chamada: o compare dele é sincronizado, e um compartilhado faria os relatórios esperarem uns pelos outros.
     */
    static Comparator<ItemEstoque> peloNome() {
        Collator alfabetica = Collator.getInstance(Locale.forLanguageTag("pt-BR"));
        alfabetica.setStrength(Collator.PRIMARY);
        return Comparator.comparing(ItemEstoque::nomeMaterial, Comparator.nullsLast(alfabetica))
                .thenComparing(ItemEstoque::id, Comparator.nullsLast(Comparator.naturalOrder()));
    }

    private static ListaItensEstoque lista(List<ItemEstoque> itens) {
        return new ListaItensEstoque(itens.size() > MAX_ITENS_ESTOQUE ? List.copyOf(itens.subList(0, MAX_ITENS_ESTOQUE)) : itens,
                itens.size());
    }
}
