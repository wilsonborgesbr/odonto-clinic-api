package com.example.demo.service;

import com.example.demo.dto.ComissaoDTOs.AjusteComissao;
import com.example.demo.dto.ComissaoDTOs.AlterarBase;
import com.example.demo.dto.ComissaoDTOs.AlterarPercentualDentista;
import com.example.demo.dto.ComissaoDTOs.AlterarPercentualProcedimento;
import com.example.demo.dto.ComissaoDTOs.AlterarRegras;
import com.example.demo.dto.ComissaoDTOs.AlterarRemuneracao;
import com.example.demo.dto.ComissaoDTOs.CatalogoProcedimentos;
import com.example.demo.dto.ComissaoDTOs.ProcedimentoDoCatalogo;
import com.example.demo.dto.ComissaoDTOs.Regra;
import com.example.demo.dto.ComissaoDTOs.RegrasDentista;
import com.example.demo.dto.ComissaoDTOs.ComissaoDentista;
import com.example.demo.dto.ComissaoDTOs.ComissaoProcedimento;
import com.example.demo.dto.ComissaoDTOs.Comissoes;
import com.example.demo.dto.ComissaoDTOs.ConfiguracaoComissao;
import com.example.demo.dto.ComissaoDTOs.FaturamentoDentista;
import com.example.demo.dto.ComissaoDTOs.FaturamentoPorDentista;
import com.example.demo.dto.ComissaoDTOs.FaturamentoSemDentista;
import com.example.demo.dto.ComissaoDTOs.Fechamento;
import com.example.demo.dto.ComissaoDTOs.ItemComissao;
import com.example.demo.dto.ComissaoDTOs.NovoFechamento;
import com.example.demo.dto.ComissaoDTOs.PagarFechamento;
import com.example.demo.dto.ComissaoDTOs.PaginaFechamentos;
import com.example.demo.dto.ComissaoDTOs.PercentualDentista;
import com.example.demo.dto.ComissaoDTOs.SemDentista;
import com.example.demo.dto.ComissaoDTOs.TotaisComissao;
import com.example.demo.dto.ComissaoDTOs.TotaisFaturamentoDentistas;
import com.example.demo.dto.RelatorioDTOs.Periodo;
import com.example.demo.enums.BaseComissaoEnum;
import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.StatusFechamentoComissaoEnum;
import com.example.demo.enums.TipoItemComissaoEnum;
import com.example.demo.enums.EscopoRegraComissaoEnum;
import com.example.demo.enums.EspecialidadeEnum;
import com.example.demo.enums.ModeloRemuneracaoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.enums.TipoCalculoRegraEnum;
import com.example.demo.model.RegraComissao;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaPagar;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Dentista;
import com.example.demo.model.FechamentoComissao;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.User;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.service.ComissaoApuracao.Calculo;
import com.example.demo.service.ComissaoApuracao.Congelado;
import com.example.demo.service.ComissaoApuracao.ItemAtual;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.FusoGravacao;
import com.example.demo.util.PeriodoRelatorio;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Collator;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Comissões de dentistas parceiros e faturamento por dentista (docs/contrato-modulo-relatorios.md, seções 14 a 22). */
@Service
public class ComissaoService {

    static final String MSG_SO_DONO = "Somente o proprietário ou um sócio pode alterar as comissões.";
    static final String MSG_DENTISTA = "Dentista não encontrado.";
    static final String MSG_PROCEDIMENTO = "Procedimento não encontrado.";
    static final String MSG_FECHAMENTO = "Fechamento não encontrado.";
    static final String MSG_NADA_A_FECHAR = "Não há comissão a fechar para este dentista no período.";
    static final String MSG_NEGATIVO = "O total do fechamento ficaria negativo. Os ajustes continuam pendentes para um próximo fechamento.";
    static final String MSG_FUTURO = "A data final não pode ser posterior à data atual.";
    static final String MSG_PAGAMENTO_FUTURO = "A data do pagamento não pode ser depois de hoje.";
    static final String MSG_731 = "O período máximo é de 731 dias. Selecione um período menor.";
    static final String MSG_CONCORRENTE = "Outro fechamento foi registrado simultaneamente. Atualize a página e confira os valores antes de fechar novamente.";
    static final String MSG_JA_PAGO = "Este fechamento já foi pago.";
    static final String MSG_FOI_CANCELADO = "Este fechamento foi cancelado.";
    static final String MSG_JA_CANCELADO = "Este fechamento já foi cancelado.";
    static final String MSG_ALTERADO = "O fechamento foi alterado simultaneamente. Atualize a página.";
    static final String MSG_SO_O_ULTIMO = "Apenas o fechamento mais recente do dentista pode ser cancelado.";
    static final String MSG_COM_AJUSTES = "Fechamento com ajustes vinculados aos seus itens. Cancelamento não permitido.";
    static final String MSG_PERCENTUAL = "Informe um percentual de 0 a 100, com até 2 casas decimais.";
    static final String MSG_SEM_DENTISTA = "Vincule um dentista ao procedimento antes de definir a comissão.";
    static final String MSG_INFORME_DENTISTA = "Informe o dentista.";
    static final String MSG_VALOR_DIARIA = "Informe o valor da diária, maior que zero e com até 2 casas decimais.";
    static final String MSG_ESCOPO = "Tipo de regra inválido. Informe Especialidade ou Procedimento.";
    static final String MSG_ESPECIALIDADE = "Selecione a especialidade da regra.";
    static final String MSG_PROCEDIMENTO_REGRA = "Selecione o procedimento da regra.";
    static final String MSG_TIPO_CALCULO = "Tipo de cálculo inválido. Informe Percentual ou Valor fixo.";
    static final String MSG_ESPECIALIDADE_DUPLICADA = "Já existe uma regra para esta especialidade.";
    static final String MSG_PROCEDIMENTO_DUPLICADO = "Já existe uma regra para este procedimento.";
    static final String MSG_MODELO = "Modelo de comissão inválido. Informe Sem comissão, Percentual, Diária, Diária mais percentual ou Valor fixo.";
    static final String MSG_VALOR_FIXO = "Informe um valor fixo maior que zero e de até R$ 100.000,00.";
    static final String MSG_SO_UM = "Informe apenas o percentual ou o valor fixo.";
    static final long MAX_DIARIA = 10_000_000L;
    static final long MAX_VALOR_FIXO = 10_000_000L;
    static final int MAX_ITENS = 1000;
    private static final BigDecimal CEM = BigDecimal.valueOf(100);
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final MongoTemplate mongoTemplate;
    private final ComissaoApuracao apuracao;
    private final AgregacaoDiariaService caixa;
    private final VersaoFinanceiroService versoes;
    private Clock relogio = Clock.systemUTC();

    public ComissaoService(MongoTemplate mongoTemplate, ComissaoApuracao apuracao, AgregacaoDiariaService caixa,
                           VersaoFinanceiroService versoes) {
        this.mongoTemplate = mongoTemplate;
        this.apuracao = apuracao;
        this.caixa = caixa;
        this.versoes = versoes;
    }

    // ───────────── apuração ─────────────

    /** O que se acumula de um dentista no período. Centavos. */
    private static final class Soma {
        long base;
        long gerada;
        long fechada;
        long aFechar;
        long itensAFechar;
        long semPercentual;
        long ajustes;
        long diarias;
        long diariasFechadas;
        long diariasAFechar;
        long quantidadeDiariasAFechar;
    }

    private record Apuracao(Map<String, Soma> porDentista, long semDentistaBase, long semDentistaItens, List<ItemAtual> aFechar,
                            List<com.example.demo.model.AjusteComissao> pendentes) {}

    public Comissoes comissoes(String de, String ate, String dentistaId) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        PeriodoRelatorio periodo = periodo(de, ate, FusoBrasil.hoje(relogio), false);
        String dentista = ComissaoApuracao.vazioComoNulo(dentistaId);
        Map<String, Dentista> dentistas = dentistas(clinicaId);
        if (dentista != null && !dentistas.containsKey(dentista)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_DENTISTA);
        }
        BaseComissaoEnum base = base(clinicaId);
        Apuracao a = apurar(clinicaId, base, periodo, dentista, dentistas);

        List<ComissaoDentista> linhas = new ArrayList<>();
        Soma total = new Soma();
        a.porDentista().forEach((id, s) -> {
            Dentista d = dentistas.get(id);
            linhas.add(new ComissaoDentista(id, d == null ? null : d.getNomeCompleto(), d == null ? null : ativo(d),
                    percentual(d == null ? null : d.getPercentualComissaoPadrao()), reais(s.base), reais(s.gerada), reais(s.fechada),
                    reais(s.aFechar), s.itensAFechar, s.semPercentual, reais(s.ajustes),
                    reais(s.aFechar + s.diariasAFechar + s.ajustes), d == null ? null : modeloEfetivo(d),
                    d == null || d.getValorDiaria() == null ? null : reais(d.getValorDiaria()), reais(s.diarias),
                    reais(s.diariasFechadas), reais(s.diariasAFechar), s.quantidadeDiariasAFechar,
                    d == null ? null : d.getValorFixoPadraoCentavos()));
            total.base += s.base;
            total.gerada += s.gerada;
            total.fechada += s.fechada;
            total.aFechar += s.aFechar;
            total.ajustes += s.ajustes;
            total.diarias += s.diarias;
            total.diariasFechadas += s.diariasFechadas;
            total.diariasAFechar += s.diariasAFechar;
        });
        linhas.sort(Comparator.comparing((ComissaoDentista l) -> l.comissaoGerada().add(l.diarias())).reversed()
                .thenComparing(ComissaoDentista::nome, Comparator.nullsLast(alfabetica()))
                .thenComparing(ComissaoDentista::dentistaId));
        total.base += a.semDentistaBase();

        List<ItemComissao> itens = null;
        List<AjusteComissao> ajustes = null;
        if (dentista != null) {
            Dentista d = dentistas.get(dentista);
            List<ItemAtual> ordenados = a.aFechar().stream()
                    .sorted(Comparator.comparing(ItemAtual::data).thenComparing(ItemAtual::chave)).limit(MAX_ITENS).toList();
            Map<String, String> nomes = nomesDePacientes(clinicaId, ordenados.stream().map(ItemAtual::pacienteId).toList(),
                    a.pendentes().stream().map(com.example.demo.model.AjusteComissao::getPacienteId).toList());
            itens = ordenados.stream().map(i -> {
                boolean diaria = i.tipo() == TipoItemComissaoEnum.DIARIA;
                Calculo c = diaria ? Calculo.NENHUM : efetivo(i, d);
                return new ItemComissao(i.chave(), i.tipo(), i.contaReceberId(), i.recebimentoId(), i.procedimentoId(), i.pacienteId(),
                        nomes.get(i.pacienteId()), i.data(), diaria ? null : reais(i.valorBase()), percentual(c.percentual()),
                        reais(ComissaoApuracao.comissaoDoItem(i, c)), diaria ? null : base, i.disputaGanha(),
                        i.diariaId(), i.tipoDiaria(), origem(i), tipoCalculo(c), c.fixo() ? ComissaoApuracao.parteFixa(i, c.valorFixo()) : null);
            }).toList();
            ajustes = a.pendentes().stream().map(x -> ajuste(x, nomes)).toList();
        }
        return new Comissoes(new Periodo(periodo.de(), periodo.ate()), base, linhas,
                new SemDentista(reais(a.semDentistaBase()), a.semDentistaItens()),
                new TotaisComissao(reais(total.base), reais(total.gerada), reais(total.fechada), reais(total.aFechar),
                        reais(total.ajustes), reais(total.aFechar + total.diariasAFechar + total.ajustes), reais(total.diarias),
                        reais(total.diariasFechadas), reais(total.diariasAFechar)), itens, ajustes);
    }

    /**
     * Itens congelados contam pelo valor do fechamento e pelo dentista dele; os demais, pelo estado de hoje e pelo dentista
     * da conta (ou do procedimento). {@code aFechar} são os itens abertos com comissão.
     */
    private Apuracao apurar(String clinicaId, BaseComissaoEnum base, PeriodoRelatorio periodo, String dentistaId,
                            Map<String, Dentista> dentistas) {
        List<ItemAtual> atuais = new ArrayList<>(apuracao.semDobraEntreBases(clinicaId,
                apuracao.itensAtuais(clinicaId, base, periodo.de(), periodo.ate(), dentistaId)));
        atuais.addAll(apuracao.diarias(clinicaId, periodo.de(), periodo.ate(), dentistaId));
        Set<String> fechados = apuracao.fechadosPorChave(clinicaId, atuais.stream().map(ItemAtual::chave).toList()).keySet();
        Map<String, Soma> porDentista = new HashMap<>();
        apuracao.congeladosNoPeriodo(clinicaId, periodo.de(), periodo.ate(), dentistaId).forEach((id, c) -> {
            Soma s = porDentista.computeIfAbsent(id, k -> new Soma());
            s.base += c.valorBase();
            s.gerada += c.comissao();
            s.fechada += c.comissao();
            s.diarias += c.diarias();
            s.diariasFechadas += c.diarias();
        });
        long semBase = 0;
        long semItens = 0;
        List<ItemAtual> aFechar = new ArrayList<>();
        for (ItemAtual i : atuais) {
            if (fechados.contains(i.chave())) {
                continue;
            }
            Dentista d = i.dentistaId() == null ? null : dentistas.get(i.dentistaId());
            if (d == null) {
                if (i.tipo() == TipoItemComissaoEnum.DIARIA || i.valorBase() <= 0) {
                    continue;
                }
                semBase += i.valorBase();
                semItens++;
                continue;
            }
            Calculo c = i.tipo() == TipoItemComissaoEnum.DIARIA ? Calculo.NENHUM : efetivo(i, d);
            if (i.tipo() != TipoItemComissaoEnum.DIARIA && i.valorBase() <= 0 && !c.fixo()) {
                // Procedimento de valor zero (convênio) só conta quando rende valor fixo
                continue;
            }
            Soma s = porDentista.computeIfAbsent(d.getId(), k -> new Soma());
            if (i.tipo() == TipoItemComissaoEnum.DIARIA) {
                s.diarias += i.valorBase();
                if (i.valorBase() > 0) {
                    s.diariasAFechar += i.valorBase();
                    s.quantidadeDiariasAFechar++;
                    aFechar.add(i);
                }
                continue;
            }
            long comissao = ComissaoApuracao.comissaoDoItem(i, c);
            s.base += i.valorBase();
            s.gerada += comissao;
            if (!c.temComissao()) {
                if (avisaSemPercentual(d) && !deRegra(i)) {
                    s.semPercentual++;
                }
            } else if (comissao > 0) {
                s.aFechar += comissao;
                s.itensAFechar++;
                aFechar.add(i);
            }
        }
        List<com.example.demo.model.AjusteComissao> pendentes = apuracao.ajustesPendentes(clinicaId, dentistaId);
        for (com.example.demo.model.AjusteComissao x : pendentes) {
            porDentista.computeIfAbsent(x.getDentistaId(), k -> new Soma()).ajustes += nulo(x.getValor());
        }
        return new Apuracao(porDentista, semBase, semItens, aFechar, pendentes);
    }

    /**
     * O retrato da conta (ou do procedimento); sem ele, o padrão atual do dentista. Em DIARIA e NENHUM gravados, o percentual
     * não gera repasse; sem modelo gravado, vale a regra da Fase 3.
     */
    static Calculo efetivo(ItemAtual i, Dentista d) {
        if (d != null && (d.getModeloRemuneracao() == ModeloRemuneracaoEnum.DIARIA || d.getModeloRemuneracao() == ModeloRemuneracaoEnum.NENHUM)) {
            return Calculo.NENHUM;
        }
        if (i.valorFixoRetratado() != null) {
            return new Calculo(null, i.valorFixoRetratado());
        }
        if (i.percentualRetratado() != null) {
            return new Calculo(i.percentualRetratado(), null);
        }
        return padrao(d);
    }

    /** O padrão atual do dentista: o valor fixo, quando há; senão o percentual. */
    private static Calculo padrao(Dentista d) {
        if (d == null) {
            return Calculo.NENHUM;
        }
        return d.getValorFixoPadraoCentavos() != null ? new Calculo(null, d.getValorFixoPadraoCentavos())
                : new Calculo(d.getPercentualComissaoPadrao(), null);
    }

    private static TipoCalculoRegraEnum tipoCalculo(Calculo c) {
        return !c.temComissao() ? null : c.fixo() ? TipoCalculoRegraEnum.VALOR_FIXO : TipoCalculoRegraEnum.PERCENTUAL;
    }

    /** De onde veio o percentual do item: o do retrato (nulo se anterior às regras); sem retrato, o padrão do dentista. */
    private static OrigemPercentualEnum origem(ItemAtual i) {
        if (i.tipo() == TipoItemComissaoEnum.DIARIA) {
            return null;
        }
        return retratado(i) ? i.origemRetrato() : OrigemPercentualEnum.PADRAO;
    }

    /** Percentual zero dado por uma regra é escolha do dono (coberto pela diária), não falta de percentual. */
    private static boolean deRegra(ItemAtual i) {
        return retratado(i)
                && (i.origemRetrato() == OrigemPercentualEnum.PROCEDIMENTO || i.origemRetrato() == OrigemPercentualEnum.ESPECIALIDADE);
    }

    private static boolean retratado(ItemAtual i) {
        return i.percentualRetratado() != null || i.valorFixoRetratado() != null;
    }

    /** Item sem comissão só é aviso para quem recebe por percentual ou valor fixo (ou não escolheu modelo). */
    private static boolean avisaSemPercentual(Dentista d) {
        return d.getModeloRemuneracao() == null || d.getModeloRemuneracao() == ModeloRemuneracaoEnum.PERCENTUAL
                || d.getModeloRemuneracao() == ModeloRemuneracaoEnum.VALOR_FIXO;
    }

    /** O modelo gravado; sem ele, PERCENTUAL com percentual padrão, senão NENHUM. */
    static ModeloRemuneracaoEnum modeloEfetivo(Dentista d) {
        if (d.getModeloRemuneracao() != null) {
            return d.getModeloRemuneracao();
        }
        return d.getPercentualComissaoPadrao() != null ? ModeloRemuneracaoEnum.PERCENTUAL : ModeloRemuneracaoEnum.NENHUM;
    }

    // ───────────── fechamentos ─────────────

    public Fechamento fechar(NovoFechamento pedido) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        User quem = AuthContextHelper.currentUser();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        String dentistaId = pedido == null ? null : ComissaoApuracao.vazioComoNulo(pedido.dentistaId());
        if (dentistaId == null) {
            throw new CampoInvalidoException("dentistaId", MSG_INFORME_DENTISTA);
        }
        PeriodoRelatorio periodo = periodo(pedido.de(), pedido.ate(), hoje, true);
        if (periodo.ate().isAfter(hoje)) {
            throw new CampoInvalidoException("ate", MSG_FUTURO);
        }
        Map<String, Dentista> dentistas = dentistas(clinicaId);
        Dentista dentista = dentistas.get(dentistaId);
        if (dentista == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_DENTISTA);
        }
        BaseComissaoEnum base = base(clinicaId);
        apuracao.conciliarDentista(clinicaId, dentistaId);
        Apuracao a = apurar(clinicaId, base, periodo, dentistaId, dentistas);
        if (a.aFechar().isEmpty() && a.pendentes().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NADA_A_FECHAR);
        }

        List<FechamentoComissao.Item> itens = new ArrayList<>();
        long valorBase = 0;
        long bruta = 0;
        long diarias = 0;
        int quantidadeDiarias = 0;
        for (ItemAtual i : a.aFechar().stream().sorted(Comparator.comparing(ItemAtual::data).thenComparing(ItemAtual::chave)).toList()) {
            if (i.tipo() == TipoItemComissaoEnum.DIARIA) {
                diarias += i.valorBase();
                quantidadeDiarias++;
                itens.add(FechamentoComissao.Item.builder().chave(i.chave()).tipo(i.tipo()).diariaId(i.diariaId())
                        .tipoDiaria(i.tipoDiaria()).data(i.data()).valorBase(i.valorBase()).valorComissao(i.valorBase()).build());
                continue;
            }
            Calculo c = efetivo(i, dentista);
            long comissao = ComissaoApuracao.comissaoDoItem(i, c);
            boolean fixo = c.fixo();
            valorBase += i.valorBase();
            bruta += comissao;
            itens.add(FechamentoComissao.Item.builder().chave(i.chave()).tipo(i.tipo()).contaReceberId(i.contaReceberId())
                    .recebimentoId(i.recebimentoId()).procedimentoId(i.procedimentoId()).pacienteId(i.pacienteId()).data(i.data())
                    .valorBase(i.valorBase()).percentual(c.percentual()).valorComissao(comissao).baseCalculo(base)
                    .disputaGanha(i.disputaGanha()).origemPercentual(origem(i)).tipoCalculo(tipoCalculo(c))
                    .valorFixoCentavos(fixo ? ComissaoApuracao.parteFixa(i, c.valorFixo()) : null)
                    .valorParcelaCentavos(fixo && i.tipo() != TipoItemComissaoEnum.PROCEDIMENTO ? i.valorParcela() : null).build());
        }
        long valorAjustes = a.pendentes().stream().mapToLong(x -> nulo(x.getValor())).sum();
        if (bruta + diarias + valorAjustes < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NEGATIVO);
        }
        FechamentoComissao f = FechamentoComissao.builder().clinicaId(clinicaId).dentistaId(dentistaId)
                .dentistaNome(dentista.getNomeCompleto()).periodoInicio(periodo.de()).periodoFim(periodo.ate()).base(base)
                .valorBase(valorBase).valorComissaoBruta(bruta).valorAjustes(valorAjustes).valorFinal(bruta + diarias + valorAjustes)
                .valorDiarias(diarias).quantidadeDiarias(quantidadeDiarias)
                .quantidadeItens(itens.size()).quantidadeAjustes(a.pendentes().size())
                .status(StatusFechamentoComissaoEnum.FECHADO)
                .travaItens(itens.isEmpty() ? null : true).travaAjustes(a.pendentes().isEmpty() ? null : true)
                .fechadoEm(FusoGravacao.agora(relogio)).fechadoPorUserId(quem.getId()).fechadoPorNome(quem.getName())
                .itens(itens).ajustes(a.pendentes()).build();
        try {
            f = mongoTemplate.insert(f);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CONCORRENTE);
        }
        if (!a.pendentes().isEmpty()) {
            mongoTemplate.updateMulti(Query.query(Criteria.where("clinicaId").is(clinicaId).and("fechamentoId").is(null)
                            .and("chave").in(a.pendentes().stream().map(com.example.demo.model.AjusteComissao::getChave).toList())),
                    new Update().set("fechamentoId", f.getId()), com.example.demo.model.AjusteComissao.class);
        }
        return fechamento(f, true);
    }

    public PaginaFechamentos fechamentos(String dentistaId, String status, Integer pagina, Integer tamanho) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        StatusFechamentoComissaoEnum situacao = RelatorioService.opcao(status, "status", null, StatusFechamentoComissaoEnum.values());
        int numero = RelatorioService.pagina(pagina);
        int porPagina = RelatorioService.tamanho(tamanho);
        Criteria c = Criteria.where("clinicaId").is(clinicaId);
        String dentista = ComissaoApuracao.vazioComoNulo(dentistaId);
        if (dentista != null) {
            c.and("dentistaId").is(dentista);
        }
        if (situacao != null) {
            c.and("status").is(situacao);
        }
        long total = mongoTemplate.count(Query.query(c), FechamentoComissao.class);
        Query q = Query.query(c).with(Sort.by(Sort.Order.desc("fechadoEm"), Sort.Order.desc("_id")))
                .skip((long) numero * porPagina).limit(porPagina);
        q.fields().exclude("itens", "ajustes");
        List<Fechamento> lista = mongoTemplate.find(q, FechamentoComissao.class).stream().map(f -> fechamento(f, false)).toList();
        return new PaginaFechamentos(lista, numero, porPagina, total);
    }

    public Fechamento fechamento(String id) {
        return fechamento(buscar(id), true);
    }

    public Fechamento pagar(String id, PagarFechamento pedido) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        User quem = AuthContextHelper.currentUser();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        FechamentoComissao f = buscar(id);
        exigirAberto(f, MSG_FOI_CANCELADO);
        String texto = pedido == null ? null : pedido.dataPagamento();
        LocalDate dia = texto == null || texto.isBlank() ? hoje : RelatorioService.data(texto, "dataPagamento");
        if (dia.isAfter(hoje)) {
            throw new CampoInvalidoException("dataPagamento", MSG_PAGAMENTO_FUTURO);
        }
        boolean lancar = (pedido == null || !Boolean.FALSE.equals(pedido.gerarContaPagar())) && nulo(f.getValorFinal()) > 0;
        String contaPagarId = lancar ? new ObjectId().toHexString() : null;
        f.setStatus(StatusFechamentoComissaoEnum.PAGO);
        f.setPagoEm(FusoGravacao.agora(relogio));
        f.setPagoPorUserId(quem.getId());
        f.setPagoPorNome(quem.getName());
        f.setDataPagamento(dia);
        f.setContaPagarId(contaPagarId);
        f = gravar(f);
        if (lancar) {
            mongoTemplate.insert(ContaPagar.builder().id(contaPagarId).clinicaId(clinicaId)
                    .descricao("Comissões de " + f.getDentistaNome() + ": " + DIA.format(f.getPeriodoInicio()) + " a "
                            + DIA.format(f.getPeriodoFim()))
                    .categoria(CategoriaContaPagarEnum.COMISSAO).fornecedor(f.getDentistaNome())
                    .valor(BigDecimal.valueOf(f.getValorFinal(), 2).doubleValue())
                    .tipoPagamento(TipoPagamentoProcedimentoEnum.A_VISTA).numeroParcelas(1).parcelaAtual(1)
                    .dataVencimento(dia).dataPagamento(dia).status(StatusFinanceiroEnum.PAGO)
                    .createdAt(FusoGravacao.agora(relogio)).updatedAt(FusoGravacao.agora(relogio)).build());
            versoes.mudou(clinicaId);
        }
        return fechamento(f, true);
    }

    /**
     * Só o FECHADO mais recente do dentista, sem ajuste ligado aos itens dele. Os ajustes que ele levava voltam a ficar
     * pendentes antes de ele deixar de valer: uma queda no meio não deixa ajuste preso num fechamento cancelado.
     */
    public Fechamento cancelar(String id) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        User quem = AuthContextHelper.currentUser();
        FechamentoComissao f = buscar(id);
        exigirAberto(f, MSG_JA_CANCELADO);
        FechamentoComissao ultimo = mongoTemplate.findOne(Query.query(Criteria.where("clinicaId").is(clinicaId)
                        .and("dentistaId").is(f.getDentistaId())
                        .and("status").in(StatusFechamentoComissaoEnum.FECHADO, StatusFechamentoComissaoEnum.PAGO))
                .with(Sort.by(Sort.Order.desc("fechadoEm"), Sort.Order.desc("_id"))).limit(1), FechamentoComissao.class);
        if (ultimo == null || !ultimo.getId().equals(f.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SO_O_ULTIMO);
        }
        if (mongoTemplate.exists(Query.query(Criteria.where("clinicaId").is(clinicaId).and("fechamentoOrigemId").is(f.getId())),
                com.example.demo.model.AjusteComissao.class)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_COM_AJUSTES);
        }
        mongoTemplate.updateMulti(Query.query(Criteria.where("clinicaId").is(clinicaId).and("fechamentoId").is(f.getId())),
                new Update().unset("fechamentoId"), com.example.demo.model.AjusteComissao.class);
        f.setStatus(StatusFechamentoComissaoEnum.CANCELADO);
        f.setTravaItens(null);
        f.setTravaAjustes(null);
        f.setCanceladoEm(FusoGravacao.agora(relogio));
        f.setCanceladoPorUserId(quem.getId());
        f.setCanceladoPorNome(quem.getName());
        return fechamento(gravar(f), true);
    }

    private FechamentoComissao buscar(String id) {
        FechamentoComissao f = id == null || !ObjectId.isValid(id) ? null : mongoTemplate.findOne(
                Query.query(Criteria.where("id").is(id).and("clinicaId").is(AuthContextHelper.currentClinicaId())),
                FechamentoComissao.class);
        if (f == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_FECHAMENTO);
        }
        return f;
    }

    private static void exigirAberto(FechamentoComissao f, String cancelado) {
        if (f.getStatus() == StatusFechamentoComissaoEnum.PAGO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_JA_PAGO);
        }
        if (f.getStatus() == StatusFechamentoComissaoEnum.CANCELADO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, cancelado);
        }
    }

    /** Grava pelo controle de versão: de dois pedidos ao mesmo tempo, só um passa. */
    private FechamentoComissao gravar(FechamentoComissao f) {
        try {
            return mongoTemplate.save(f);
        } catch (OptimisticLockingFailureException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_ALTERADO);
        }
    }

    private Fechamento fechamento(FechamentoComissao f, boolean completo) {
        List<ItemComissao> itens = null;
        List<AjusteComissao> ajustes = null;
        if (completo) {
            List<FechamentoComissao.Item> doFechamento = f.getItens() == null ? List.of() : f.getItens();
            List<com.example.demo.model.AjusteComissao> incluidos = f.getAjustes() == null ? List.of() : f.getAjustes();
            Map<String, String> nomes = nomesDePacientes(f.getClinicaId(), doFechamento.stream().map(FechamentoComissao.Item::getPacienteId).toList(),
                    incluidos.stream().map(com.example.demo.model.AjusteComissao::getPacienteId).toList());
            itens = doFechamento.stream().map(i -> {
                boolean diaria = i.getTipo() == TipoItemComissaoEnum.DIARIA;
                return new ItemComissao(i.getChave(), i.getTipo(), i.getContaReceberId(), i.getRecebimentoId(),
                        i.getProcedimentoId(), i.getPacienteId(), nomes.get(i.getPacienteId()), i.getData(),
                        diaria ? null : reais(nulo(i.getValorBase())), percentual(i.getPercentual()), reais(nulo(i.getValorComissao())),
                        i.getBaseCalculo(), Boolean.TRUE.equals(i.getDisputaGanha()), i.getDiariaId(), i.getTipoDiaria(),
                        i.getOrigemPercentual(), i.getTipoCalculo(), i.getValorFixoCentavos());
            }).toList();
            ajustes = incluidos.stream().map(x -> ajuste(x, nomes)).toList();
        }
        return new Fechamento(f.getId(), f.getDentistaId(), f.getDentistaNome(), f.getPeriodoInicio(), f.getPeriodoFim(), f.getBase(),
                reais(nulo(f.getValorBase())), reais(nulo(f.getValorComissaoBruta())), reais(nulo(f.getValorAjustes())),
                reais(nulo(f.getValorFinal())), f.getQuantidadeItens() == null ? 0 : f.getQuantidadeItens(),
                f.getQuantidadeAjustes() == null ? 0 : f.getQuantidadeAjustes(), f.getStatus(), FusoGravacao.noBrasil(f.getFechadoEm()), f.getFechadoPorNome(),
                FusoGravacao.noBrasil(f.getPagoEm()), f.getPagoPorNome(), f.getDataPagamento(), f.getContaPagarId(),
                FusoGravacao.noBrasil(f.getCanceladoEm()),
                f.getCanceladoPorNome(), f.getVersao(), itens, ajustes, reais(nulo(f.getValorDiarias())),
                f.getQuantidadeDiarias() == null ? 0 : f.getQuantidadeDiarias());
    }

    private static AjusteComissao ajuste(com.example.demo.model.AjusteComissao x, Map<String, String> nomes) {
        return new AjusteComissao(x.getChave(), x.getItemChave(), x.getFechamentoOrigemId(), x.getMotivo(), x.getContaReceberId(),
                x.getRecebimentoId(), x.getProcedimentoId(), x.getPacienteId(), nomes.get(x.getPacienteId()),
                reais(nulo(x.getValorBaseAnterior())), reais(nulo(x.getValorBaseAtual())), percentual(x.getPercentual()),
                reais(nulo(x.getValor())), FusoGravacao.noBrasil(x.getCriadoEm()), x.getDiariaId(), x.getValorFixoCentavos());
    }

    // ───────────── configuração ─────────────

    public ConfiguracaoComissao configuracao() {
        String clinicaId = AuthContextHelper.currentClinicaId();
        List<PercentualDentista> lista = dentistas(clinicaId).values().stream()
                .sorted(Comparator.comparing((Dentista d) -> !ativo(d))
                        .thenComparing(Dentista::getNomeCompleto, Comparator.nullsLast(alfabetica()))
                        .thenComparing(Dentista::getId))
                .map(ComissaoService::percentualDentista).toList();
        return new ConfiguracaoComissao(base(clinicaId), AuthContextHelper.currentUser().temAcessoTotal(), lista);
    }

    public ConfiguracaoComissao alterarBase(AlterarBase pedido) {
        exigirDono();
        String texto = pedido == null ? null : pedido.baseComissao();
        BaseComissaoEnum base = RelatorioService.opcao(texto == null || texto.isBlank() ? "?" : texto, "baseComissao", null,
                BaseComissaoEnum.values());
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(AuthContextHelper.currentClinicaId())),
                new Update().set("baseComissao", base).set("updatedAt", FusoGravacao.agora(relogio)), Clinica.class);
        return configuracao();
    }

    public PercentualDentista alterarPercentualDentista(String dentistaId, AlterarPercentualDentista pedido) {
        exigirDono();
        String clinicaId = AuthContextHelper.currentClinicaId();
        Dentista d = dentistas(clinicaId).get(dentistaId);
        if (d == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_DENTISTA);
        }
        Double percentual = validar(pedido == null ? null : pedido.percentualComissaoPadrao(), "percentualComissaoPadrao");
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(d.getId()).and("clinicaId").is(clinicaId)),
                definir(definir(new Update(), "percentualComissaoPadrao", percentual), "valorFixoPadraoCentavos",
                        percentual != null ? null : d.getValorFixoPadraoCentavos()).set("updatedAt", FusoGravacao.agora(relogio)), Dentista.class);
        d.setPercentualComissaoPadrao(percentual);
        if (percentual != null) {
            // Percentual e valor fixo padrão não convivem: gravar o percentual remove o fixo
            d.setValorFixoPadraoCentavos(null);
        }
        return percentualDentista(d);
    }

    /** Modelo de repasse e valores do dentista; o que não se aplica ao modelo é apagado. */
    public PercentualDentista alterarRemuneracao(String dentistaId, AlterarRemuneracao pedido) {
        exigirDono();
        String clinicaId = AuthContextHelper.currentClinicaId();
        Dentista d = dentistas(clinicaId).get(dentistaId);
        if (d == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_DENTISTA);
        }
        String texto = pedido == null ? null : pedido.modeloRemuneracao();
        ModeloRemuneracaoEnum modelo;
        try {
            modelo = texto == null ? null : ModeloRemuneracaoEnum.valueOf(texto.trim());
        } catch (IllegalArgumentException e) {
            modelo = null;
        }
        if (modelo == null) {
            throw new CampoInvalidoException("modeloRemuneracao", MSG_MODELO);
        }
        boolean comPercentual = modelo == ModeloRemuneracaoEnum.PERCENTUAL || modelo == ModeloRemuneracaoEnum.MISTO;
        boolean comFixo = modelo == ModeloRemuneracaoEnum.VALOR_FIXO || modelo == ModeloRemuneracaoEnum.MISTO;
        boolean comDiaria = modelo == ModeloRemuneracaoEnum.DIARIA || modelo == ModeloRemuneracaoEnum.MISTO;
        Double percentual = comPercentual ? validar(pedido.percentualComissaoPadrao(), "percentualComissaoPadrao") : null;
        if (modelo == ModeloRemuneracaoEnum.PERCENTUAL && percentual == null) {
            throw new CampoInvalidoException("percentualComissaoPadrao", MSG_PERCENTUAL);
        }
        Long fixo = comFixo ? validarValorFixo(pedido.valorFixoPadraoCentavos(), "valorFixoPadraoCentavos") : null;
        if (modelo == ModeloRemuneracaoEnum.VALOR_FIXO && fixo == null) {
            throw new CampoInvalidoException("valorFixoPadraoCentavos", MSG_VALOR_FIXO);
        }
        if (percentual != null && fixo != null) {
            throw new CampoInvalidoException("valorFixoPadraoCentavos", MSG_SO_UM);
        }
        Long diaria = comDiaria ? valorDaDiaria(pedido.valorDiaria(), "valorDiaria") : null;
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(d.getId()).and("clinicaId").is(clinicaId)),
                definir(definir(definir(new Update().set("modeloRemuneracao", modelo), "percentualComissaoPadrao", percentual),
                        "valorDiaria", diaria), "valorFixoPadraoCentavos", fixo)
                        .set("updatedAt", FusoGravacao.agora(relogio)), Dentista.class);
        d.setModeloRemuneracao(modelo);
        d.setPercentualComissaoPadrao(percentual);
        d.setValorDiaria(diaria);
        d.setValorFixoPadraoCentavos(fixo);
        return percentualDentista(d);
    }

    /** Valor de diária em reais: maior que zero, até R$ 100.000,00 e 2 casas. Devolve centavos. */
    static long valorDaDiaria(BigDecimal valor, String campo) {
        if (valor == null || valor.signum() <= 0 || valor.stripTrailingZeros().scale() > 2
                || valor.movePointRight(2).compareTo(BigDecimal.valueOf(MAX_DIARIA)) > 0) {
            throw new CampoInvalidoException(campo, MSG_VALOR_DIARIA);
        }
        return valor.movePointRight(2).longValueExact();
    }

    /** Valor fixo em centavos inteiros: de 1 a R$ 100.000,00; nulo continua nulo. */
    static Long validarValorFixo(BigDecimal valor, String campo) {
        if (valor == null) {
            return null;
        }
        if (valor.signum() <= 0 || valor.stripTrailingZeros().scale() > 0 || valor.compareTo(BigDecimal.valueOf(MAX_VALOR_FIXO)) > 0) {
            throw new CampoInvalidoException(campo, MSG_VALOR_FIXO);
        }
        return valor.longValueExact();
    }

    public ComissaoProcedimento procedimento(String id) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        return comissaoProcedimento(procedimento(clinicaId, id), dentistas(clinicaId));
    }

    /** Muda o procedimento e as contas a receber dele; o que já entrou em fechamento não muda. */
    public ComissaoProcedimento alterarPercentualProcedimento(String id, AlterarPercentualProcedimento pedido) {
        exigirDono();
        String clinicaId = AuthContextHelper.currentClinicaId();
        Procedimento p = procedimento(clinicaId, id);
        if (ComissaoApuracao.vazioComoNulo(p.getDentistaId()) == null) {
            throw new CampoInvalidoException("percentualComissaoAplicado", MSG_SEM_DENTISTA);
        }
        Double percentual = validar(pedido == null ? null : pedido.percentualComissaoAplicado(), "percentualComissaoAplicado");
        Long fixo = validarValorFixo(pedido == null ? null : pedido.valorFixoComissaoCentavos(), "valorFixoComissaoCentavos");
        if (percentual != null && fixo != null) {
            throw new CampoInvalidoException("valorFixoComissaoCentavos", MSG_SO_UM);
        }
        Map<String, Dentista> dentistas = dentistas(clinicaId);
        OrigemPercentualEnum origem = OrigemPercentualEnum.MANUAL;
        if (percentual == null && fixo == null) {
            // Sem ajuste manual vale a regra; sem regra, o padrão atual do dentista (sem retrato), como antes das regras
            Dentista d = dentistas.get(p.getDentistaId());
            RegraComissaoResolver.Resolvido r = d == null ? null : RegraComissaoResolver.resolver(d, p.getNomeProcedimento());
            boolean daRegra = r != null && r.origem() != OrigemPercentualEnum.PADRAO;
            percentual = daRegra ? r.percentual() : null;
            fixo = daRegra ? r.valorFixo() : null;
            origem = daRegra ? r.origem() : null;
        }
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(p.getId()).and("clinicaId").is(clinicaId)),
                retrato(new Update(), percentual, fixo, origem).set("updatedAt", FusoGravacao.agora(relogio)), Procedimento.class);
        mongoTemplate.updateMulti(Query.query(Criteria.where("clinicaId").is(clinicaId).and("procedimentoId").is(p.getId())),
                retrato(new Update(), percentual, fixo, origem), ContaReceber.class);
        p.setPercentualComissaoAplicado(percentual);
        p.setValorFixoComissaoCentavos(fixo);
        p.setOrigemPercentualComissao(origem);
        return comissaoProcedimento(p, dentistas);
    }

    private Procedimento procedimento(String clinicaId, String id) {
        Procedimento p = id == null ? null : mongoTemplate.findOne(
                Query.query(Criteria.where("id").is(id).and("clinicaId").is(clinicaId)), Procedimento.class);
        if (p == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_PROCEDIMENTO);
        }
        return p;
    }

    /** O retrato (percentual ou valor fixo) e a origem; nulo remove o campo. */
    static Update retrato(Update u, Double percentual, Long fixo, OrigemPercentualEnum origem) {
        return definir(definir(definir(u, "percentualComissaoAplicado", percentual), "valorFixoComissaoCentavos", fixo),
                "origemPercentualComissao", origem);
    }

    private static ComissaoProcedimento comissaoProcedimento(Procedimento p, Map<String, Dentista> dentistas) {
        Dentista d = p.getDentistaId() == null ? null : dentistas.get(p.getDentistaId());
        boolean retratado = p.getPercentualComissaoAplicado() != null || p.getValorFixoComissaoCentavos() != null;
        RegraComissaoResolver.Resolvido pelaRegra = d == null ? null : RegraComissaoResolver.resolver(d, p.getNomeProcedimento());
        boolean naoGera = d == null || d.getModeloRemuneracao() == ModeloRemuneracaoEnum.DIARIA
                || d.getModeloRemuneracao() == ModeloRemuneracaoEnum.NENHUM;
        Calculo c = naoGera ? Calculo.NENHUM : p.getValorFixoComissaoCentavos() != null ? new Calculo(null, p.getValorFixoComissaoCentavos())
                : p.getPercentualComissaoAplicado() != null ? new Calculo(p.getPercentualComissaoAplicado(), null) : padrao(d);
        return new ComissaoProcedimento(p.getId(), ComissaoApuracao.vazioComoNulo(p.getDentistaId()),
                d == null ? null : d.getNomeCompleto(), percentual(p.getPercentualComissaoAplicado()),
                percentual(d == null ? null : d.getPercentualComissaoPadrao()), d == null ? null : modeloEfetivo(d),
                p.getEspecialidade(), d == null ? null : retratado ? p.getOrigemPercentualComissao() : OrigemPercentualEnum.PADRAO,
                pelaRegra == null ? null : percentual(pelaRegra.percentual()), tipoCalculo(c), p.getValorFixoComissaoCentavos(),
                d == null ? null : d.getValorFixoPadraoCentavos(), pelaRegra == null ? null : pelaRegra.valorFixo(),
                c.fixo() && c.valorFixo() > Math.max(0, ComissaoApuracao.centavos(p.getValor())));
    }

    private static PercentualDentista percentualDentista(Dentista d) {
        return new PercentualDentista(d.getId(), d.getNomeCompleto(), ativo(d), percentual(d.getPercentualComissaoPadrao()),
                modeloEfetivo(d), d.getValorDiaria() == null ? null : reais(d.getValorDiaria()), regras(d),
                d.getValorFixoPadraoCentavos());
    }

    // ───────────── regras por especialidade e procedimento ─────────────

    public CatalogoProcedimentos catalogo() {
        return new CatalogoProcedimentos(Arrays.stream(NomeProcedimentoEnum.values())
                .map(n -> new ProcedimentoDoCatalogo(n, n.getLabel(), n.getEspecialidade())).toList(),
                List.of(EspecialidadeEnum.values()));
    }

    public RegrasDentista regras(String dentistaId) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        return regrasDentista(dentistaDaClinica(clinicaId, dentistaId));
    }

    /** Substitui a lista inteira. O que já foi retratado não muda: as regras valem nos próximos vínculos. */
    public RegrasDentista alterarRegras(String dentistaId, AlterarRegras pedido) {
        exigirDono();
        String clinicaId = AuthContextHelper.currentClinicaId();
        Dentista d = dentistaDaClinica(clinicaId, dentistaId);
        List<Regra> pedidas = pedido == null || pedido.regras() == null ? List.of() : pedido.regras();
        List<RegraComissao> regras = new ArrayList<>();
        Set<EspecialidadeEnum> especialidades = EnumSet.noneOf(EspecialidadeEnum.class);
        Set<NomeProcedimentoEnum> procedimentos = EnumSet.noneOf(NomeProcedimentoEnum.class);
        for (int i = 0; i < pedidas.size(); i++) {
            Regra r = pedidas.get(i);
            String campo = "regras[" + i + "].";
            if (r == null) {
                throw new CampoInvalidoException(campo + "escopo", MSG_ESCOPO);
            }
            EscopoRegraComissaoEnum escopo = valor(EscopoRegraComissaoEnum.class, r.escopo());
            if (escopo == null) {
                throw new CampoInvalidoException(campo + "escopo", MSG_ESCOPO);
            }
            RegraComissao nova = new RegraComissao();
            nova.setEscopo(escopo);
            if (escopo == EscopoRegraComissaoEnum.ESPECIALIDADE) {
                EspecialidadeEnum e = valor(EspecialidadeEnum.class, r.especialidade());
                if (e == null) {
                    throw new CampoInvalidoException(campo + "especialidade", MSG_ESPECIALIDADE);
                }
                if (!especialidades.add(e)) {
                    throw new CampoInvalidoException(campo + "especialidade", MSG_ESPECIALIDADE_DUPLICADA);
                }
                nova.setEspecialidade(e);
            } else {
                NomeProcedimentoEnum n = valor(NomeProcedimentoEnum.class, r.nomeProcedimento());
                if (n == null) {
                    throw new CampoInvalidoException(campo + "nomeProcedimento", MSG_PROCEDIMENTO_REGRA);
                }
                if (!procedimentos.add(n)) {
                    throw new CampoInvalidoException(campo + "nomeProcedimento", MSG_PROCEDIMENTO_DUPLICADO);
                }
                nova.setNomeProcedimento(n);
            }
            boolean semTipo = r.tipoCalculo() == null || r.tipoCalculo().isBlank();
            TipoCalculoRegraEnum tipo = semTipo ? TipoCalculoRegraEnum.PERCENTUAL : valor(TipoCalculoRegraEnum.class, r.tipoCalculo());
            if (tipo == null) {
                throw new CampoInvalidoException(campo + "tipoCalculo", MSG_TIPO_CALCULO);
            }
            nova.setTipoCalculo(tipo);
            if (tipo == TipoCalculoRegraEnum.VALOR_FIXO) {
                Long fixo = validarValorFixo(r.valorFixoCentavos(), campo + "valorFixoCentavos");
                if (fixo == null) {
                    throw new CampoInvalidoException(campo + "valorFixoCentavos", MSG_VALOR_FIXO);
                }
                nova.setValorFixoCentavos(fixo);
            } else {
                Double percentual = validar(r.percentual(), campo + "percentual");
                if (percentual == null) {
                    throw new CampoInvalidoException(campo + "percentual", MSG_PERCENTUAL);
                }
                nova.setPercentual(percentual);
            }
            regras.add(nova);
        }
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(d.getId()).and("clinicaId").is(clinicaId)),
                new Update().set("regrasComissao", regras).set("updatedAt", FusoGravacao.agora(relogio)), Dentista.class);
        d.setRegrasComissao(regras);
        return regrasDentista(d);
    }

    private Dentista dentistaDaClinica(String clinicaId, String dentistaId) {
        Dentista d = dentistaId == null ? null : dentistas(clinicaId).get(dentistaId);
        if (d == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_DENTISTA);
        }
        return d;
    }

    private static RegrasDentista regrasDentista(Dentista d) {
        return new RegrasDentista(d.getId(), d.getNomeCompleto(), modeloEfetivo(d), percentual(d.getPercentualComissaoPadrao()), regras(d),
                d.getValorFixoPadraoCentavos());
    }

    /** As de especialidade primeiro, depois as de procedimento, cada grupo na ordem do enum. */
    private static List<Regra> regras(Dentista d) {
        if (d.getRegrasComissao() == null) {
            return List.of();
        }
        return d.getRegrasComissao().stream()
                .sorted(Comparator.comparing((RegraComissao r) -> r.getEscopo() == EscopoRegraComissaoEnum.PROCEDIMENTO)
                        .thenComparing(r -> r.getEspecialidade() == null ? -1 : r.getEspecialidade().ordinal())
                        .thenComparing(r -> r.getNomeProcedimento() == null ? -1 : r.getNomeProcedimento().ordinal()))
                .map(r -> new Regra(r.getEscopo().name(), r.getEspecialidade() == null ? null : r.getEspecialidade().name(),
                        r.getNomeProcedimento() == null ? null : r.getNomeProcedimento().name(),
                        (r.getTipoCalculo() == null ? TipoCalculoRegraEnum.PERCENTUAL : r.getTipoCalculo()).name(), percentual(r.getPercentual()),
                        r.getValorFixoCentavos() == null ? null : BigDecimal.valueOf(r.getValorFixoCentavos())))
                .toList();
    }

    private static <E extends Enum<E>> E valor(Class<E> tipo, String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(tipo, texto.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static void exigirDono() {
        if (!AuthContextHelper.currentUser().temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_SO_DONO);
        }
    }

    /** De 0 a 100, até 2 casas; nulo remove. */
    static Double validar(BigDecimal percentual, String campo) {
        if (percentual == null) {
            return null;
        }
        if (percentual.signum() < 0 || percentual.compareTo(CEM) > 0 || percentual.stripTrailingZeros().scale() > 2) {
            throw new CampoInvalidoException(campo, MSG_PERCENTUAL);
        }
        return percentual.doubleValue();
    }

    // ───────────── faturamento por dentista ─────────────

    private static final class Receita {
        long bruto;
        long liquido;
        long recebimentos;
        final Set<String> pacientes = new HashSet<>();
        long procedimentos;
        long produzido;

        void somar(AgregacaoDiariaService.LinhaCaixa l) {
            bruto += l.bruto();
            liquido += l.liquido();
            recebimentos++;
            pacientes.add(l.pacienteId());
        }
    }

    public FaturamentoPorDentista faturamentoPorDentista(String de, String ate) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        PeriodoRelatorio periodo = periodo(de, ate, FusoBrasil.hoje(relogio), false);
        Map<String, Dentista> dentistas = dentistas(clinicaId);
        BaseComissaoEnum base = base(clinicaId);

        Map<String, Receita> porDentista = new LinkedHashMap<>();
        Receita sem = new Receita();
        Receita total = new Receita();
        for (AgregacaoDiariaService.LinhaCaixa l : caixa.linhasDoCaixa(clinicaId, periodo.de(), periodo.ate(), null)) {
            (dentistas.containsKey(l.dentistaId()) ? porDentista.computeIfAbsent(l.dentistaId(), k -> new Receita()) : sem).somar(l);
            total.somar(l);
        }
        Query concluidos = Query.query(Criteria.where("clinicaId").is(clinicaId).and("status").is(StatusProcedimentoEnum.CONCLUIDO)
                .and("dataRealizacao").gte(periodo.de()).lte(periodo.ate()));
        concluidos.fields().include("dentistaId", "valor");
        for (Procedimento p : mongoTemplate.find(concluidos, Procedimento.class)) {
            String id = ComissaoApuracao.vazioComoNulo(p.getDentistaId());
            Receita r = id != null && dentistas.containsKey(id) ? porDentista.computeIfAbsent(id, k -> new Receita()) : sem;
            long valor = Math.max(0, ComissaoApuracao.centavos(p.getValor()));
            r.procedimentos++;
            r.produzido += valor;
            total.procedimentos++;
            total.produzido += valor;
        }
        Map<String, Soma> comissoes = apurar(clinicaId, base, periodo, null, dentistas).porDentista();
        comissoes.forEach((id, s) -> {
            if ((s.gerada != 0 || s.diarias != 0) && dentistas.containsKey(id)) {
                porDentista.computeIfAbsent(id, k -> new Receita());
            }
        });

        long comissaoTotal = 0;
        long diariasTotal = 0;
        List<FaturamentoDentista> linhas = new ArrayList<>();
        for (Map.Entry<String, Receita> e : porDentista.entrySet()) {
            Dentista d = dentistas.get(e.getKey());
            Receita r = e.getValue();
            Soma s = comissoes.get(e.getKey());
            long comissao = s == null ? 0 : s.gerada;
            long diarias = s == null ? 0 : s.diarias;
            comissaoTotal += comissao;
            diariasTotal += diarias;
            linhas.add(new FaturamentoDentista(d.getId(), d.getNomeCompleto(), ativo(d), reais(r.bruto), reais(r.bruto - r.liquido),
                    reais(r.liquido), participacao(r.liquido, total.liquido), r.recebimentos, r.pacientes.size(),
                    ticket(r.liquido, r.pacientes.size()), r.procedimentos, reais(r.produzido), reais(comissao),
                    reais(r.liquido - comissao - diarias), reais(diarias), reais(comissao + diarias)));
        }
        linhas.sort(Comparator.comparing(FaturamentoDentista::receitaLiquida).reversed()
                .thenComparing(FaturamentoDentista::nome, Comparator.nullsLast(alfabetica()))
                .thenComparing(FaturamentoDentista::dentistaId));
        return new FaturamentoPorDentista(new Periodo(periodo.de(), periodo.ate()), base, linhas,
                new FaturamentoSemDentista(reais(sem.bruto), reais(sem.bruto - sem.liquido), reais(sem.liquido),
                        participacao(sem.liquido, total.liquido), sem.recebimentos, sem.pacientes.size(),
                        ticket(sem.liquido, sem.pacientes.size()), sem.procedimentos, reais(sem.produzido)),
                new TotaisFaturamentoDentistas(reais(total.bruto), reais(total.bruto - total.liquido), reais(total.liquido),
                        total.recebimentos, total.pacientes.size(), ticket(total.liquido, total.pacientes.size()), total.procedimentos,
                        reais(total.produzido), reais(comissaoTotal), reais(total.liquido - comissaoTotal - diariasTotal),
                        reais(diariasTotal), reais(comissaoTotal + diariasTotal)));
    }

    private static BigDecimal participacao(long parte, long total) {
        return total == 0 ? null : BigDecimal.valueOf(parte).multiply(CEM).divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal ticket(long liquido, int pacientes) {
        return pacientes == 0 ? null : BigDecimal.valueOf(liquido, 2).divide(BigDecimal.valueOf(pacientes), 2, RoundingMode.HALF_UP);
    }

    // ───────────── apoio ─────────────

    /**
     * {@code de} e {@code ate} como na seção 1 do contrato, com o teto de 731 dias. Sem os dois: o mês de hoje, a menos que
     * sejam obrigatórios (fechamento).
     */
    static PeriodoRelatorio periodo(String de, String ate, LocalDate hoje, boolean obrigatorio) {
        boolean semDe = de == null || de.isBlank();
        boolean semAte = ate == null || ate.isBlank();
        if (semDe && semAte && !obrigatorio) {
            return PeriodoRelatorio.mesDe(hoje);
        }
        if (semDe || semAte) {
            throw new CampoInvalidoException(semDe ? "de" : "ate", "Informe a data inicial e a data final.");
        }
        PeriodoRelatorio periodo = new PeriodoRelatorio(RelatorioService.data(de, "de"), RelatorioService.data(ate, "ate"));
        if (periodo.ate().isBefore(periodo.de())) {
            throw new CampoInvalidoException("ate", "A data final não pode ser anterior à inicial.");
        }
        if (periodo.dias() > PeriodoRelatorio.MAX_DIAS) {
            throw new CampoInvalidoException("ate", MSG_731);
        }
        return periodo;
    }

    private BaseComissaoEnum base(String clinicaId) {
        Query q = Query.query(Criteria.where("id").is(clinicaId));
        q.fields().include("baseComissao");
        Clinica c = mongoTemplate.findOne(q, Clinica.class);
        return c == null || c.getBaseComissao() == null ? BaseComissaoEnum.RECEBIDO_LIQUIDO : c.getBaseComissao();
    }

    /** Todos os dentistas da clínica, ativos ou não, pelo id. */
    Map<String, Dentista> dentistas(String clinicaId) {
        Query q = Query.query(Criteria.where("clinicaId").is(clinicaId));
        q.fields().include("nomeCompleto", "ativo", "percentualComissaoPadrao", "clinicaId", "modeloRemuneracao", "valorDiaria",
                "regrasComissao", "valorFixoPadraoCentavos");
        return mongoTemplate.find(q, Dentista.class).stream().collect(Collectors.toMap(Dentista::getId, Function.identity()));
    }

    @SafeVarargs
    private Map<String, String> nomesDePacientes(String clinicaId, Collection<String>... grupos) {
        Set<String> ids = new HashSet<>();
        for (Collection<String> g : grupos) {
            g.stream().filter(id -> id != null && ObjectId.isValid(id)).forEach(ids::add);
        }
        Map<String, String> nomes = new HashMap<>();
        for (List<String> lote : ComissaoApuracao.lotes(ids)) {
            Query q = Query.query(Criteria.where("id").in(lote).and("clinicaId").is(clinicaId));
            q.fields().include("nomeCompleto");
            mongoTemplate.find(q, Paciente.class).forEach(p -> nomes.put(p.getId(), p.getNomeCompleto()));
        }
        return nomes;
    }

    private static Update definir(Update u, String campo, Object valor) {
        return valor == null ? u.unset(campo) : u.set(campo, valor);
    }

    private static Boolean ativo(Dentista d) {
        return Boolean.TRUE.equals(d.getAtivo());
    }

    static Comparator<String> alfabetica() {
        Collator c = Collator.getInstance(Locale.forLanguageTag("pt-BR"));
        c.setStrength(Collator.PRIMARY);
        return c::compare;
    }

    static BigDecimal reais(long centavos) {
        return BigDecimal.valueOf(centavos, 2);
    }

    static BigDecimal percentual(Double valor) {
        return valor == null ? null : BigDecimal.valueOf(valor).setScale(2, RoundingMode.HALF_UP);
    }

    private static long nulo(Long valor) {
        return valor == null ? 0 : valor;
    }
}
