package com.example.demo.service;

import com.example.demo.dto.ComissaoDTOs.AlterarDiaria;
import com.example.demo.dto.ComissaoDTOs.Diaria;
import com.example.demo.dto.ComissaoDTOs.Diarias;
import com.example.demo.dto.ComissaoDTOs.LoteDiarias;
import com.example.demo.dto.ComissaoDTOs.NovaDiaria;
import com.example.demo.dto.ComissaoDTOs.ResultadoLote;
import com.example.demo.dto.ComissaoDTOs.SugestaoDiaria;
import com.example.demo.dto.ComissaoDTOs.SugestoesDiaria;
import com.example.demo.dto.RelatorioDTOs.Periodo;
import com.example.demo.enums.ModeloRemuneracaoEnum;
import com.example.demo.enums.OrigemDiariaEnum;
import com.example.demo.enums.SituacaoDiariaEnum;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusFechamentoComissaoEnum;
import com.example.demo.enums.TipoDiariaEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Dentista;
import com.example.demo.model.DiariaDentista;
import com.example.demo.model.FechamentoComissao;
import com.example.demo.model.User;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.FusoGravacao;
import com.example.demo.util.PeriodoRelatorio;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Diárias de atendimento dos dentistas parceiros (contrato, seção 26). Valores em centavos. */
@Service
public class DiariaDentistaService {

    static final String MSG_NAO_ENCONTRADA = "Diária não encontrada.";
    static final String MSG_NAO_RECEBE = "Dentista sem modelo de diária. Altere o modelo de comissão para Diária ou Diária mais percentual.";
    static final String MSG_SEM_VALOR = "Valor da diária não cadastrado. Defina o valor em Configuração antes de lançar.";
    static final String MSG_FORA_DO_PADRAO = "Somente o proprietário ou um sócio pode lançar diária com valor diferente do padrão.";
    static final String MSG_FUTURA = "A data da diária não pode ser posterior à data atual.";
    static final String MSG_DUPLICADA = "Data já possui diária lançada para este dentista.";
    static final String MSG_FECHADA = "Diária incluída em fechamento. Para alterá-la, cancele o fechamento.";
    static final String MSG_OBSERVACAO = "A observação deve ter no máximo 200 caracteres.";
    static final String MSG_TIPO = "Tipo de diária inválido. Informe Diária inteira ou Meia diária.";
    static final String MSG_ORIGEM = "Origem inválida. Informe Sugestão da agenda ou Lançamento manual.";
    static final int MAX_LOTE = 62;

    private final MongoTemplate mongoTemplate;
    private final ComissaoService comissoes;
    private final ComissaoApuracao apuracao;
    private Clock relogio = Clock.systemUTC();

    public DiariaDentistaService(MongoTemplate mongoTemplate, ComissaoService comissoes, ComissaoApuracao apuracao) {
        this.mongoTemplate = mongoTemplate;
        this.comissoes = comissoes;
        this.apuracao = apuracao;
    }

    // ───────────── leitura ─────────────

    public Diarias listar(String dentistaId, String de, String ate) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        PeriodoRelatorio periodo = ComissaoService.periodo(de, ate, FusoBrasil.hoje(relogio), false);
        Map<String, Dentista> dentistas = comissoes.dentistas(clinicaId);
        String dentista = filtro(dentistaId, dentistas);
        Criteria c = Criteria.where("clinicaId").is(clinicaId).and("data").gte(periodo.de()).lte(periodo.ate());
        if (dentista != null) {
            c.and("dentistaId").is(dentista);
        }
        List<DiariaDentista> lista = mongoTemplate.find(Query.query(c), DiariaDentista.class);
        List<Diaria> diarias = respostas(clinicaId, lista, dentistas).stream()
                .sorted(Comparator.comparing(Diaria::data).thenComparing(Diaria::dentistaNome, Comparator.nullsLast(ComissaoService.alfabetica()))
                        .thenComparing(Diaria::id))
                .toList();
        long total = lista.stream().mapToLong(d -> nulo(d.getValor())).sum();
        return new Diarias(new Periodo(periodo.de(), periodo.ate()), diarias, diarias.size(), ComissaoService.reais(total));
    }

    /** Dias com atendimento realizado na agenda, sem diária, dos dentistas que recebem por diária. */
    public SugestoesDiaria sugestoes(String dentistaId, String de, String ate) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        PeriodoRelatorio periodo = ComissaoService.periodo(de, ate, FusoBrasil.hoje(relogio), false);
        Map<String, Dentista> dentistas = comissoes.dentistas(clinicaId);
        String dentista = filtro(dentistaId, dentistas);
        Set<String> elegiveis = new HashSet<>();
        dentistas.values().stream().filter(DiariaDentistaService::recebeDiaria)
                .filter(d -> dentista == null || d.getId().equals(dentista)).forEach(d -> elegiveis.add(d.getId()));
        List<SugestaoDiaria> sugestoes = new ArrayList<>();
        // Dia futuro não vira sugestão: o lançamento o recusaria
        LocalDate hoje = FusoBrasil.hoje(relogio);
        LocalDate fim = periodo.ate().isAfter(hoje) ? hoje : periodo.ate();
        if (!elegiveis.isEmpty() && !fim.isBefore(periodo.de())) {
            Query agenda = Query.query(Criteria.where("clinicaId").is(clinicaId).and("dentistaId").in(elegiveis)
                    .and("status").is(StatusAgendamentoEnum.REALIZADO)
                    .and("dataHoraInicio").gte(periodo.de().atStartOfDay()).lt(fim.plusDays(1).atStartOfDay()));
            agenda.fields().include("dentistaId", "dataHoraInicio");
            Map<String, Map<LocalDate, Long>> porDia = new HashMap<>();
            for (Agendamento a : mongoTemplate.find(agenda, Agendamento.class)) {
                porDia.computeIfAbsent(a.getDentistaId(), k -> new TreeMap<>())
                        .merge(a.getDataHoraInicio().toLocalDate(), 1L, Long::sum);
            }
            Set<String> jaLancadas = new HashSet<>();
            if (!porDia.isEmpty()) {
                Query lancadas = Query.query(Criteria.where("clinicaId").is(clinicaId).and("dentistaId").in(porDia.keySet())
                        .and("data").gte(periodo.de()).lte(fim));
                lancadas.fields().include("dentistaId", "data");
                mongoTemplate.find(lancadas, DiariaDentista.class).forEach(d -> jaLancadas.add(d.getDentistaId() + "|" + d.getData()));
            }
            porDia.forEach((id, dias) -> {
                Dentista d = dentistas.get(id);
                dias.forEach((dia, atendimentos) -> {
                    if (!jaLancadas.contains(id + "|" + dia)) {
                        sugestoes.add(new SugestaoDiaria(id, d.getNomeCompleto(), dia, atendimentos,
                                d.getValorDiaria() == null ? null : ComissaoService.reais(d.getValorDiaria())));
                    }
                });
            });
        }
        sugestoes.sort(Comparator.comparing(SugestaoDiaria::data)
                .thenComparing(SugestaoDiaria::dentistaNome, Comparator.nullsLast(ComissaoService.alfabetica()))
                .thenComparing(SugestaoDiaria::dentistaId));
        return new SugestoesDiaria(new Periodo(periodo.de(), periodo.ate()), sugestoes);
    }

    // ───────────── lançamento ─────────────

    public Diaria lancar(NovaDiaria pedido) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        Map<String, Dentista> dentistas = comissoes.dentistas(clinicaId);
        Dentista d = dentistaQueRecebe(pedido == null ? null : pedido.dentistaId(), dentistas);
        LocalDate dia = dia(pedido.data());
        TipoDiariaEnum tipo = tipo(pedido.tipo());
        long valor = valor(d, tipo, pedido.valor());
        DiariaDentista nova = nova(clinicaId, d, dia, tipo, valor, OrigemDiariaEnum.MANUAL, observacao(pedido.observacao()));
        try {
            nova = mongoTemplate.insert(nova);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_DUPLICADA);
        }
        return respostas(clinicaId, List.of(nova), dentistas).get(0);
    }

    /** As sugestões confirmadas em 1 clique: valor padrão, origem AGENDA; dias que já têm diária são pulados. */
    public ResultadoLote lote(LoteDiarias pedido) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        Map<String, Dentista> dentistas = comissoes.dentistas(clinicaId);
        Dentista d = dentistaQueRecebe(pedido == null ? null : pedido.dentistaId(), dentistas);
        List<String> textos = pedido.datas() == null ? List.of() : pedido.datas();
        if (textos.isEmpty()) {
            throw new CampoInvalidoException("datas", "Selecione ao menos uma data.");
        }
        if (textos.size() > MAX_LOTE) {
            throw new CampoInvalidoException("datas", "Selecione no máximo 62 datas por lançamento.");
        }
        Set<LocalDate> dias = new LinkedHashSet<>();
        for (String texto : textos) {
            LocalDate dia = texto == null || texto.isBlank() ? null : RelatorioService.data(texto, "datas");
            if (dia == null) {
                throw new CampoInvalidoException("datas", "Informe a data.");
            }
            if (dia.isAfter(FusoBrasil.hoje(relogio))) {
                throw new CampoInvalidoException("datas", MSG_FUTURA);
            }
            dias.add(dia);
        }
        TipoDiariaEnum tipo = tipo(pedido.tipo());
        OrigemDiariaEnum origem = origem(pedido.origem());
        String observacao = observacao(pedido.observacao());
        long valor = valor(d, tipo, null);
        List<DiariaDentista> criadas = new ArrayList<>();
        List<LocalDate> ignoradas = new ArrayList<>();
        for (LocalDate dia : dias.stream().sorted().toList()) {
            try {
                criadas.add(mongoTemplate.insert(nova(clinicaId, d, dia, tipo, valor, origem, observacao)));
            } catch (DuplicateKeyException e) {
                ignoradas.add(dia);
            }
        }
        return new ResultadoLote(respostas(clinicaId, criadas, dentistas), ignoradas);
    }

    public Diaria alterar(String id, AlterarDiaria pedido) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        DiariaDentista diaria = aberta(clinicaId, id);
        Map<String, Dentista> dentistas = comissoes.dentistas(clinicaId);
        Dentista d = dentistas.get(diaria.getDentistaId());
        TipoDiariaEnum tipo = tipo(pedido == null ? null : pedido.tipo());
        long valor = valor(d, tipo, pedido == null ? null : pedido.valor());
        diaria.setTipo(tipo);
        diaria.setValor(valor);
        diaria.setObservacao(observacao(pedido == null ? null : pedido.observacao()));
        diaria.setAtualizadoEm(FusoGravacao.agora(relogio));
        return respostas(clinicaId, List.of(mongoTemplate.save(diaria)), dentistas).get(0);
    }

    public void excluir(String id) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        mongoTemplate.remove(aberta(clinicaId, id));
    }

    // ───────────── apoio ─────────────

    /** Só diária fora de fechamento ativo pode mudar. */
    private DiariaDentista aberta(String clinicaId, String id) {
        DiariaDentista d = id == null || !ObjectId.isValid(id) ? null : mongoTemplate.findOne(
                Query.query(Criteria.where("id").is(id).and("clinicaId").is(clinicaId)), DiariaDentista.class);
        if (d == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NAO_ENCONTRADA);
        }
        if (!apuracao.fechadosPorChave(clinicaId, List.of(ComissaoApuracao.chaveDiaria(d.getId()))).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_FECHADA);
        }
        return d;
    }

    private DiariaDentista nova(String clinicaId, Dentista d, LocalDate dia, TipoDiariaEnum tipo, long valor, OrigemDiariaEnum origem,
                                String observacao) {
        User quem = AuthContextHelper.currentUser();
        return DiariaDentista.builder().clinicaId(clinicaId).dentistaId(d.getId()).data(dia).tipo(tipo).valor(valor).origem(origem)
                .observacao(observacao).criadoPorUserId(quem.getId()).criadoPorNome(quem.getName())
                .criadoEm(FusoGravacao.agora(relogio)).atualizadoEm(FusoGravacao.agora(relogio)).build();
    }

    private static String filtro(String dentistaId, Map<String, Dentista> dentistas) {
        String id = ComissaoApuracao.vazioComoNulo(dentistaId);
        if (id != null && !dentistas.containsKey(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ComissaoService.MSG_DENTISTA);
        }
        return id;
    }

    private static Dentista dentistaQueRecebe(String dentistaId, Map<String, Dentista> dentistas) {
        String id = ComissaoApuracao.vazioComoNulo(dentistaId);
        if (id == null) {
            throw new CampoInvalidoException("dentistaId", ComissaoService.MSG_INFORME_DENTISTA);
        }
        Dentista d = dentistas.get(id);
        if (d == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ComissaoService.MSG_DENTISTA);
        }
        if (!recebeDiaria(d)) {
            throw new CampoInvalidoException("dentistaId", MSG_NAO_RECEBE);
        }
        return d;
    }

    private static boolean recebeDiaria(Dentista d) {
        ModeloRemuneracaoEnum m = ComissaoService.modeloEfetivo(d);
        return m == ModeloRemuneracaoEnum.DIARIA || m == ModeloRemuneracaoEnum.MISTO;
    }

    private LocalDate dia(String texto) {
        if (texto == null || texto.isBlank()) {
            throw new CampoInvalidoException("data", "Informe a data.");
        }
        LocalDate dia = RelatorioService.data(texto, "data");
        if (dia.isAfter(FusoBrasil.hoje(relogio))) {
            throw new CampoInvalidoException("data", MSG_FUTURA);
        }
        return dia;
    }

    private static TipoDiariaEnum tipo(String texto) {
        if (texto == null || texto.isBlank()) {
            return TipoDiariaEnum.INTEIRA;
        }
        try {
            return TipoDiariaEnum.valueOf(texto.trim());
        } catch (IllegalArgumentException e) {
            throw new CampoInvalidoException("tipo", MSG_TIPO);
        }
    }

    /** AGENDA quando ausente (as sugestões confirmadas); MANUAL no lançamento de vários dias à mão. */
    private static OrigemDiariaEnum origem(String texto) {
        if (texto == null || texto.isBlank()) {
            return OrigemDiariaEnum.AGENDA;
        }
        try {
            return OrigemDiariaEnum.valueOf(texto.trim());
        } catch (IllegalArgumentException e) {
            throw new CampoInvalidoException("origem", MSG_ORIGEM);
        }
    }

    /** O padrão do dentista para o tipo; a meia é a metade com o centavo arredondado para cima. Nulo sem padrão. */
    static Long padrao(Dentista d, TipoDiariaEnum tipo) {
        Long inteira = d == null ? null : d.getValorDiaria();
        if (inteira == null) {
            return null;
        }
        return tipo == TipoDiariaEnum.MEIA ? (inteira + 1) / 2 : inteira;
    }

    /** Sem valor: o padrão. Valor diferente do padrão: só proprietário ou sócio. */
    private static long valor(Dentista d, TipoDiariaEnum tipo, BigDecimal informado) {
        Long padrao = padrao(d, tipo);
        if (informado == null) {
            if (padrao == null) {
                throw new CampoInvalidoException("valor", MSG_SEM_VALOR);
            }
            return padrao;
        }
        long valor = ComissaoService.valorDaDiaria(informado, "valor");
        if ((padrao == null || valor != padrao) && !AuthContextHelper.currentUser().temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_FORA_DO_PADRAO);
        }
        return valor;
    }

    private static String observacao(String texto) {
        String limpo = texto == null || texto.isBlank() ? null : texto.trim();
        if (limpo != null && limpo.length() > 200) {
            throw new CampoInvalidoException("observacao", MSG_OBSERVACAO);
        }
        return limpo;
    }

    private List<Diaria> respostas(String clinicaId, List<DiariaDentista> lista, Map<String, Dentista> dentistas) {
        Map<String, ComissaoApuracao.Fechado> fechadas = apuracao.fechadosPorChave(clinicaId,
                lista.stream().map(d -> ComissaoApuracao.chaveDiaria(d.getId())).toList());
        Map<String, StatusFechamentoComissaoEnum> status = new HashMap<>();
        Set<String> ids = new HashSet<>();
        fechadas.values().forEach(f -> ids.add(f.fechamentoId()));
        if (!ids.isEmpty()) {
            Query q = Query.query(Criteria.where("clinicaId").is(clinicaId).and("id").in(ids));
            q.fields().include("status");
            mongoTemplate.find(q, FechamentoComissao.class).forEach(f -> status.put(f.getId(), f.getStatus()));
        }
        return lista.stream().map(x -> {
            Dentista d = dentistas.get(x.getDentistaId());
            ComissaoApuracao.Fechado f = fechadas.get(ComissaoApuracao.chaveDiaria(x.getId()));
            SituacaoDiariaEnum situacao = f == null ? SituacaoDiariaEnum.ABERTA
                    : status.get(f.fechamentoId()) == StatusFechamentoComissaoEnum.PAGO ? SituacaoDiariaEnum.PAGA : SituacaoDiariaEnum.FECHADA;
            Long padrao = padrao(d, x.getTipo());
            return new Diaria(x.getId(), x.getDentistaId(), d == null ? null : d.getNomeCompleto(), x.getData(), x.getTipo(),
                    ComissaoService.reais(nulo(x.getValor())), padrao != null && padrao.equals(x.getValor()), x.getOrigem(),
                    x.getObservacao(), situacao, f == null ? null : f.fechamentoId(), x.getCriadoPorNome(),
                    FusoGravacao.noBrasil(x.getCriadoEm()));
        }).toList();
    }

    private static long nulo(Long valor) {
        return valor == null ? 0 : valor;
    }
}
