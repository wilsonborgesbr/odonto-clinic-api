package com.example.demo.service;

import com.example.demo.dto.ConvenioDTOs.BaixaLote;
import com.example.demo.dto.ConvenioDTOs.ItemLote;
import com.example.demo.dto.ConvenioDTOs.LoteBaixado;
import com.example.demo.dto.ConvenioDTOs.ResumoAReceber;
import com.example.demo.dto.ConvenioDTOs.ResumoConvenio;
import com.example.demo.dto.ConvenioDTOs.TotaisResumo;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.repository.ConvenioRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FusoBrasil;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A receber por convênio: resumo por operadora e baixa em lote do pagamento dela (docs/contrato-tabela-convenio.md, seção 7). */
@Service
public class ContaReceberConvenioService {

    static final int MAX_ITENS = 200;
    static final String MSG_DATA = "Data inválida. Use o formato AAAA-MM-DD.";
    static final String MSG_PERIODO = "A data final não pode ser anterior à inicial.";
    static final String MSG_DATA_POSTERIOR = "A data do recebimento não pode ser posterior à data atual.";
    static final String MSG_SEM_FORMA = "Informe a forma de pagamento usada.";
    static final String MSG_FORMA = "Forma de pagamento inválida.";
    static final String MSG_SEM_ITENS = "Selecione ao menos uma conta.";
    static final String MSG_MUITOS_ITENS = "Selecione no máximo 200 contas por lote.";
    static final String MSG_CONTA = "Conta a receber não encontrada neste convênio.";
    static final String MSG_REPETIDA = "Conta repetida no lote.";
    static final String MSG_SEM_VALOR = "Informe o valor recebido.";
    static final String MSG_ZERO = "Informe um valor maior que zero ou marque a glosa da diferença.";
    static final String MSG_SEM_TOTAL = "Informe o valor total do lote.";
    static final String MSG_TOTAL = "O valor total do lote (%s) não confere com a soma das contas (%s).";
    static final String MSG_CASAS = "Informe o valor com no máximo duas casas decimais.";
    static final String MSG_LOTE_ALTERADO = "Uma das contas do lote foi alterada por outra operação. Atualize os dados e tente novamente.";

    private final MongoTemplate mongoTemplate;
    private final ConvenioRepository convenios;
    private final RecebimentosContaReceber recebimentos;
    private final VersaoFinanceiroService versoes;
    private Clock relogio = Clock.systemUTC();

    public ContaReceberConvenioService(MongoTemplate mongoTemplate, ConvenioRepository convenios, RecebimentosContaReceber recebimentos,
                                       VersaoFinanceiroService versoes) {
        this.mongoTemplate = mongoTemplate;
        this.convenios = convenios;
        this.recebimentos = recebimentos;
        this.versoes = versoes;
    }

    // ───────────── resumo ─────────────

    private static final class Soma {
        long emAberto, vencido, contas, recebido, glosado;
    }

    public ResumoAReceber resumo(String deTexto, String ateTexto) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        LocalDate de = deTexto == null || deTexto.isBlank() ? hoje.withDayOfMonth(1) : data(deTexto, "de");
        LocalDate ate = ateTexto == null || ateTexto.isBlank() ? hoje : data(ateTexto, "ate");
        if (ate.isBefore(de)) {
            throw new CampoInvalidoException("ate", MSG_PERIODO);
        }
        Query q = Query.query(Criteria.where("clinicaId").is(clinicaId).and("convenioId").ne(null));
        q.fields().include("convenioId", "status", "valorTotal", "valorPago", "dataVencimento", "dataPagamento", "valorGlosado", "recebimentos");
        Map<String, Soma> porConvenio = new HashMap<>();
        for (ContaReceber c : mongoTemplate.find(q, ContaReceber.class)) {
            Soma s = porConvenio.computeIfAbsent(c.getConvenioId(), k -> new Soma());
            if (c.getStatus() == StatusFinanceiroEnum.PENDENTE || c.getStatus() == StatusFinanceiroEnum.ATRASADO) {
                long saldo = Math.max(0, centavos(c.getValorTotal()) - centavos(c.getValorPago()));
                if (saldo > 0) {
                    s.emAberto += saldo;
                    s.contas++;
                    if (c.getDataVencimento() != null && c.getDataVencimento().isBefore(hoje)) {
                        s.vencido += saldo;
                    }
                }
            }
            if (c.getRecebimentos() != null) {
                for (Recebimento r : c.getRecebimentos()) {
                    if (r.getEstornadoEm() == null && r.getData() != null && !r.getData().isBefore(de) && !r.getData().isAfter(ate)) {
                        s.recebido += centavos(r.getValor());
                    }
                }
            }
            if (c.getStatus() == StatusFinanceiroEnum.PAGO && c.getValorGlosado() != null && c.getDataPagamento() != null
                    && !c.getDataPagamento().isBefore(de) && !c.getDataPagamento().isAfter(ate)) {
                s.glosado += centavos(c.getValorGlosado());
            }
        }
        Map<String, Convenio> nomes = new HashMap<>();
        convenios.findByClinicaId(clinicaId).forEach(c -> nomes.put(c.getId(), c));
        Soma total = new Soma();
        List<ResumoConvenio> linhas = new ArrayList<>();
        porConvenio.forEach((id, s) -> {
            if (s.emAberto == 0 && s.recebido == 0 && s.glosado == 0) {
                return;
            }
            Convenio c = nomes.get(id);
            linhas.add(new ResumoConvenio(id, c == null ? null : c.getNome(), c == null ? null : c.getAtivo(), reais(s.emAberto),
                    reais(s.vencido), s.contas, reais(s.recebido), reais(s.glosado)));
            total.emAberto += s.emAberto;
            total.vencido += s.vencido;
            total.contas += s.contas;
            total.recebido += s.recebido;
            total.glosado += s.glosado;
        });
        linhas.sort(Comparator.comparing(ResumoConvenio::emAberto).reversed()
                .thenComparing(l -> l.convenioNome() == null ? "" : l.convenioNome(), String.CASE_INSENSITIVE_ORDER));
        return new ResumoAReceber(de, ate, linhas, new TotaisResumo(reais(total.emAberto), reais(total.vencido), total.contas,
                reais(total.recebido), reais(total.glosado)));
    }

    // ───────────── baixa em lote ─────────────

    private record Baixa(int posicao, String contaId, BigDecimal valor, boolean glosar) {}

    public LoteBaixado baixarLote(String convenioId, BaixaLote pedido) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        User quem = AuthContextHelper.currentUser();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        Convenio convenio = convenios.findByIdAndClinicaId(convenioId, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Convênio não encontrado."));
        BaixaLote p = pedido == null ? new BaixaLote(null, null, null, null) : pedido;

        LocalDate dia = p.data() == null || p.data().isBlank() ? hoje : data(p.data(), "data");
        if (dia.isAfter(hoje)) {
            throw new CampoInvalidoException("data", MSG_DATA_POSTERIOR);
        }
        if (p.formaPagamento() == null || p.formaPagamento().isBlank()) {
            throw new CampoInvalidoException("formaPagamento", MSG_SEM_FORMA);
        }
        FormaPagamentoEnum forma;
        try {
            forma = FormaPagamentoEnum.valueOf(p.formaPagamento().trim());
        } catch (IllegalArgumentException e) {
            throw new CampoInvalidoException("formaPagamento", MSG_FORMA);
        }
        List<ItemLote> itens = p.itens() == null ? List.of() : p.itens();
        if (itens.isEmpty()) {
            throw new CampoInvalidoException("itens", MSG_SEM_ITENS);
        }
        if (itens.size() > MAX_ITENS) {
            throw new CampoInvalidoException("itens", MSG_MUITOS_ITENS);
        }

        Set<String> ids = new HashSet<>();
        itens.forEach(i -> {
            if (i != null && i.contaReceberId() != null) {
                ids.add(i.contaReceberId().trim());
            }
        });
        Map<String, ContaReceber> lidas = new HashMap<>();
        mongoTemplate.find(Query.query(Criteria.where("id").in(ids).and("clinicaId").is(clinicaId).and("convenioId").is(convenio.getId())),
                ContaReceber.class).forEach(c -> lidas.put(c.getId(), c));

        // Tudo é validado antes de gravar: com qualquer erro, nada muda
        Map<String, Baixa> baixas = new LinkedHashMap<>();
        BigDecimal soma = BigDecimal.ZERO.setScale(2);
        for (int i = 0; i < itens.size(); i++) {
            ItemLote item = itens.get(i);
            String campo = "itens[" + i + "].";
            String id = item == null || item.contaReceberId() == null ? null : item.contaReceberId().trim();
            ContaReceber conta = id == null ? null : lidas.get(id);
            if (conta == null) {
                throw new CampoInvalidoException(campo + "contaReceberId", MSG_CONTA);
            }
            if (baixas.containsKey(id)) {
                throw new CampoInvalidoException(campo + "contaReceberId", MSG_REPETIDA);
            }
            exigirAberta(conta, campo + "contaReceberId");
            boolean glosar = Boolean.TRUE.equals(item.glosarDiferenca());
            if (item.valor() == null) {
                throw new CampoInvalidoException(campo + "valor", MSG_SEM_VALOR);
            }
            if (item.valor().stripTrailingZeros().scale() > 2) {
                throw new CampoInvalidoException(campo + "valor", MSG_CASAS);
            }
            BigDecimal valor = item.valor().setScale(2, RoundingMode.UNNECESSARY);
            if (valor.signum() < 0 || (valor.signum() == 0 && !glosar)) {
                throw new CampoInvalidoException(campo + "valor", MSG_ZERO);
            }
            BigDecimal saldo = RecebimentosContaReceber.saldo(conta);
            if (valor.compareTo(saldo) > 0) {
                throw new CampoInvalidoException(campo + "valor",
                        String.format(ContaReceberService.MSG_ACIMA_DO_SALDO, ContaReceberService.real(saldo.max(BigDecimal.ZERO))));
            }
            baixas.put(id, new Baixa(i, id, valor, glosar));
            soma = soma.add(valor);
        }
        if (p.valorTotal() == null) {
            throw new CampoInvalidoException("valorTotal", MSG_SEM_TOTAL);
        }
        if (p.valorTotal().stripTrailingZeros().scale() > 2) {
            throw new CampoInvalidoException("valorTotal", MSG_CASAS);
        }
        BigDecimal informado = p.valorTotal().setScale(2, RoundingMode.UNNECESSARY);
        if (informado.compareTo(soma) != 0) {
            throw new CampoInvalidoException("valorTotal",
                    String.format(MSG_TOTAL, ContaReceberService.real(informado), ContaReceberService.real(soma)));
        }

        String loteId = UUID.randomUUID().toString();
        BigDecimal glosado = BigDecimal.ZERO.setScale(2);
        List<String> baixadas = new ArrayList<>();
        List<Gravada> gravadas = new ArrayList<>();
        try {
            for (Baixa b : baixas.values()) {
                Gravada g = aplicar(b, lidas.get(b.contaId()), clinicaId, convenio.getId(), loteId, forma, dia, quem);
                gravadas.add(g);
                glosado = glosado.add(g.glosa());
                baixadas.add(b.contaId());
            }
        } catch (RuntimeException e) {
            // Tudo ou nada: sem transação no Mongo local (standalone), desfaz as contas já gravadas deste lote
            desfazer(gravadas, clinicaId, loteId);
            throw e;
        }
        Map<String, ContaReceber> depois = new HashMap<>();
        mongoTemplate.find(Query.query(Criteria.where("id").in(baixadas).and("clinicaId").is(clinicaId)), ContaReceber.class)
                .forEach(c -> depois.put(c.getId(), c));
        return new LoteBaixado(loteId, convenio.getId(), dia, forma, soma, glosado, baixadas.stream().map(depois::get).toList());
    }

    /** Grava uma conta do lote; se ela mudou desde a leitura, relê e confere de novo. Devolve o valor glosado. */
    /** O que uma conta do lote recebeu e como estava antes, para desfazer se outra conta do lote falhar. */
    private record Gravada(String contaId, BigDecimal valor, BigDecimal glosa, StatusFinanceiroEnum statusAntes, LocalDate pagamentoAntes) {}

    private Gravada aplicar(Baixa b, ContaReceber primeira, String clinicaId, String convenioId, String loteId, FormaPagamentoEnum forma,
                            LocalDate dia, User quem) {
        Criteria doConvenio = Criteria.where("convenioId").is(convenioId);
        for (int tentativa = 1; tentativa <= ContaReceberService.TENTATIVAS; tentativa++) {
            ContaReceber conta = tentativa == 1 ? primeira
                    : mongoTemplate.findOne(Query.query(Criteria.where("id").is(b.contaId()).and("clinicaId").is(clinicaId)
                            .and("convenioId").is(convenioId)), ContaReceber.class);
            BigDecimal saldo = conta == null ? BigDecimal.ZERO : RecebimentosContaReceber.saldo(conta);
            if (conta == null || RecebimentosContaReceber.encerrada(conta) || b.valor().compareTo(saldo) > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_LOTE_ALTERADO);
            }
            BigDecimal glosa = b.glosar() ? saldo.subtract(b.valor()) : BigDecimal.ZERO.setScale(2);
            Update quitar = glosa.signum() > 0
                    ? new Update().set("valorGlosado", glosa.doubleValue()).set("status", StatusFinanceiroEnum.PAGO).set("dataPagamento", dia)
                    : null;
            boolean gravou;
            if (b.valor().signum() > 0) {
                Recebimento r = ContaReceberService.recebimento(b.valor(), forma, conta.getFormaPagamento(), dia, OrigemRecebimentoEnum.MANUAL, quem);
                r.setLoteId(loteId);
                gravou = recebimentos.somar(conta, b.valor(), r, dia, doConvenio, quitar);
            } else {
                Update u = quitar != null ? quitar : new Update().set("status", StatusFinanceiroEnum.PAGO).set("dataPagamento", dia);
                gravou = recebimentos.quitar(conta, doConvenio, u);
            }
            if (gravou) {
                return new Gravada(conta.getId(), b.valor(), glosa, conta.getStatus(), conta.getDataPagamento());
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_LOTE_ALTERADO);
    }

    /**
     * Compensação: tira o recebimento do lote (pelo loteId), devolve o valor pago, a situação e a data de antes e apaga a
     * glosa gravada. Conta que mudou de novo é relida; a que não tem mais o que é deste lote fica como está.
     */
    private void desfazer(List<Gravada> gravadas, String clinicaId, String loteId) {
        for (int i = gravadas.size() - 1; i >= 0; i--) {
            Gravada g = gravadas.get(i);
            for (int tentativa = 1; tentativa <= ContaReceberService.TENTATIVAS; tentativa++) {
                ContaReceber atual = mongoTemplate.findOne(Query.query(Criteria.where("id").is(g.contaId()).and("clinicaId").is(clinicaId)),
                        ContaReceber.class);
                boolean temRecebimento = atual != null && atual.getRecebimentos() != null
                        && atual.getRecebimentos().stream().anyMatch(r -> loteId.equals(r.getLoteId()));
                boolean temGlosa = atual != null && g.glosa().signum() > 0 && atual.getValorGlosado() != null
                        && RecebimentosContaReceber.dinheiro(atual.getValorGlosado()).compareTo(g.glosa()) == 0;
                if (atual == null || (g.valor().signum() > 0 ? !temRecebimento : !temGlosa)) {
                    break;
                }
                Update u = new Update().set("updatedAt", LocalDateTime.now());
                if (g.valor().signum() > 0) {
                    u.pull("recebimentos", new org.bson.Document("loteId", loteId))
                            .set("valorPago", RecebimentosContaReceber.dinheiro(atual.getValorPago()).subtract(g.valor()).max(BigDecimal.ZERO).doubleValue());
                }
                if (temGlosa) {
                    u.unset("valorGlosado");
                }
                if (atual.getStatus() == StatusFinanceiroEnum.PAGO && g.statusAntes() != StatusFinanceiroEnum.PAGO) {
                    u.set("status", g.statusAntes());
                    if (g.pagamentoAntes() == null) {
                        u.unset("dataPagamento");
                    } else {
                        u.set("dataPagamento", g.pagamentoAntes());
                    }
                }
                if (mongoTemplate.updateFirst(RecebimentosContaReceber.comoFoiLida(atual), u, ContaReceber.class).getModifiedCount() > 0) {
                    versoes.mudou(clinicaId);
                    break;
                }
            }
        }
    }

    private static void exigirAberta(ContaReceber conta, String campo) {
        if (conta.getStatus() == StatusFinanceiroEnum.PAGO) {
            throw new CampoInvalidoException(campo, ContaReceberService.MSG_JA_PAGA);
        }
        if (conta.getStatus() == StatusFinanceiroEnum.CANCELADO) {
            throw new CampoInvalidoException(campo, ContaReceberService.MSG_CANCELADA);
        }
    }

    private static LocalDate data(String texto, String campo) {
        try {
            return LocalDate.parse(texto.trim());
        } catch (DateTimeParseException e) {
            throw new CampoInvalidoException(campo, MSG_DATA);
        }
    }

    private static long centavos(Double valor) {
        return valor == null ? 0 : BigDecimal.valueOf(valor).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private static BigDecimal reais(long centavos) {
        return BigDecimal.valueOf(centavos, 2);
    }
}
