package com.example.demo.service;

import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.asaasfinanceiro.CobrancaPacienteService;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.OrigemRecebimentoEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.Recebimento;
import com.example.demo.model.User;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.Parcelamento;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class ContaReceberService {

    @Autowired
    private ContaReceberRepository contaReceberRepository;

    @Autowired
    private PacienteRepository pacienteRepository;

    @Autowired
    private VinculoClinicaValidator vinculos;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private RecebimentosContaReceber recebimentos;

    @Autowired
    private CobrancaPacienteService cobrancasAsaas;

    @Autowired
    private VersaoFinanceiroService versoes;

    @Autowired
    private ComissaoApuracao comissoes;

    static final String MSG_VALOR_POSITIVO = "Valor recebido deve ser maior que zero.";
    static final String MSG_DATA_FUTURA = "A data do recebimento não pode estar no futuro.";
    static final String MSG_JA_PAGA = "Esta conta a receber já está paga.";
    static final String MSG_CANCELADA = "Esta conta a receber está cancelada.";
    static final String MSG_ACIMA_DO_SALDO = "O valor recebido não pode passar o saldo em aberto (%s).";
    static final String MSG_ALTERADA_AO_MESMO_TEMPO = "Esta conta foi alterada por outra operação. Atualize os dados e tente novamente.";
    static final int TENTATIVAS = 5;

    private Clock relogio = Clock.systemUTC();

    public ContaReceber criar(ContaReceber conta) {
        String clinicaId = AuthContextHelper.currentClinicaId();

        if (conta.getPacienteId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID do paciente é obrigatório.");
        }

        pacienteRepository.findByIdAndClinicaId(conta.getPacienteId(), clinicaId)
                .filter(Paciente::getAtivo)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente não encontrado."));

        vinculos.procedimento(conta.getProcedimentoId(), null, clinicaId);
        conta.setConvenioId(conta.getConvenioId() == null || conta.getConvenioId().isBlank() ? null : conta.getConvenioId().trim());
        vinculos.convenioAtivo(conta.getConvenioId(), null, clinicaId);
        conta.setValorGlosado(null);
        definirDentista(conta, clinicaId);

        conta.setId(null);
        conta.setClinicaId(clinicaId);
        conta.setValorPago(0.0);
        conta.setCreatedAt(LocalDateTime.now());
        conta.setUpdatedAt(LocalDateTime.now());

        if (conta.getStatus() == null) {
            conta.setStatus(StatusFinanceiroEnum.PENDENTE);
        }
        if (conta.getNumeroParcelas() == null) {
            conta.setNumeroParcelas(1);
        }

        boolean deveDividir = conta.getTipoPagamento() == TipoPagamentoProcedimentoEnum.PARCELADO
                && conta.getNumeroParcelas() != null
                && conta.getNumeroParcelas() > 1
                && conta.getValorTotal() != null
                && conta.getDataVencimento() != null;

        if (deveDividir) {
            int parcelas = conta.getNumeroParcelas();
            double[] valores = Parcelamento.dividir(conta.getValorTotal(), parcelas);
            LocalDate primeiroVencimento = conta.getDataVencimento();

            ContaReceber primeira = null;
            for (int i = 0; i < parcelas; i++) {
                ContaReceber cr = new ContaReceber();
                cr.setClinicaId(clinicaId);
                cr.setPacienteId(conta.getPacienteId());
                cr.setProcedimentoId(conta.getProcedimentoId());
                cr.setDescricao(String.format("%s · parcela %d/%d",
                        conta.getDescricao(), i + 1, parcelas));
                cr.setValorTotal(valores[i]);
                cr.setValorPago(0.0);
                cr.setFormaPagamento(conta.getFormaPagamento());
                cr.setTipoPagamento(conta.getTipoPagamento());
                cr.setNumeroParcelas(parcelas);
                cr.setParcelaAtual(i + 1);
                cr.setDataVencimento(primeiroVencimento.plusMonths(i));
                cr.setStatus(StatusFinanceiroEnum.PENDENTE);
                cr.setObservacoes(conta.getObservacoes());
                cr.setDentistaId(conta.getDentistaId());
                cr.setConvenioId(conta.getConvenioId());
                cr.setPercentualComissaoAplicado(conta.getPercentualComissaoAplicado());
                cr.setOrigemPercentualComissao(conta.getOrigemPercentualComissao());
                cr.setValorFixoComissaoCentavos(conta.getValorFixoComissaoCentavos());
                cr.setCreatedAt(LocalDateTime.now());
                cr.setUpdatedAt(LocalDateTime.now());
                ContaReceber saved = contaReceberRepository.save(cr);
                if (i == 0) primeira = saved;
            }
            versoes.mudou(clinicaId);
            return primeira;
        }

        ContaReceber salva = contaReceberRepository.save(conta);
        versoes.mudou(clinicaId);
        return salva;
    }

    public List<ContaReceber> listarTodas() {
        return listarTodas(null);
    }

    /** Com {@code convenioId}, só as contas daquele convênio. */
    public List<ContaReceber> listarTodas(String convenioId) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        return convenioId == null || convenioId.isBlank() ? contaReceberRepository.findByClinicaId(clinicaId)
                : contaReceberRepository.findByClinicaIdAndConvenioId(clinicaId, convenioId.trim());
    }

    public List<ContaReceber> buscarPorPaciente(String pacienteId) {
        return contaReceberRepository.findByClinicaIdAndPacienteId(
                AuthContextHelper.currentClinicaId(), pacienteId);
    }

    public List<ContaReceber> buscarPorStatus(StatusFinanceiroEnum status) {
        return contaReceberRepository.findByClinicaIdAndStatus(
                AuthContextHelper.currentClinicaId(), status);
    }

    public ContaReceber buscarPorId(String id) {
        return contaReceberRepository
                .findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conta a receber não encontrada."));
    }

    /** Contrato antigo (?valor=): sem forma nem data, que ficam nula e hoje. */
    public ContaReceber registrarPagamento(String id, Double valorRecebido) {
        return registrarPagamento(id, valorRecebido, null, null);
    }

    /**
     * Baixa manual: soma o valor (nunca além do saldo) e guarda no histórico com a forma usada, a data e quem registrou.
     * Depois, a cobrança Asaas em aberto da conta é cancelada, porque ficou com o valor errado.
     */
    public ContaReceber registrarPagamento(String id, Double valorRecebido, FormaPagamentoEnum forma, LocalDate data) {
        if (valorRecebido == null || valorRecebido <= 0.0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_VALOR_POSITIVO);
        }
        String clinicaId = AuthContextHelper.currentClinicaId();
        User quem = AuthContextHelper.currentUser();
        LocalDate hoje = FusoBrasil.hoje(relogio);
        if (data != null && data.isAfter(hoje)) {
            throw new CampoInvalidoException("data", MSG_DATA_FUTURA);
        }
        LocalDate dia = data != null ? data : hoje;
        BigDecimal valor = RecebimentosContaReceber.dinheiro(valorRecebido);
        if (valor.signum() <= 0) {
            throw new CampoInvalidoException("valor", MSG_VALOR_POSITIVO);
        }

        for (int tentativa = 1; tentativa <= TENTATIVAS; tentativa++) {
            ContaReceber conta = buscarPorId(id);
            if (conta.getStatus() == StatusFinanceiroEnum.PAGO) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_JA_PAGA);
            }
            if (conta.getStatus() == StatusFinanceiroEnum.CANCELADO) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CANCELADA);
            }
            BigDecimal saldo = RecebimentosContaReceber.saldo(conta);
            if (valor.compareTo(saldo) > 0) {
                throw new CampoInvalidoException("valor", String.format(MSG_ACIMA_DO_SALDO, real(saldo.max(BigDecimal.ZERO))));
            }
            Recebimento r = recebimento(valor, forma, conta.getFormaPagamento(), dia, OrigemRecebimentoEnum.MANUAL, quem);
            if (recebimentos.somar(conta, valor, r, dia, null, null)) {
                cobrancasAsaas.cancelarAbertaDaConta(clinicaId, id);
                return buscarPorId(id);
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_ALTERADA_AO_MESMO_TEMPO);
    }

    /**
     * Grava só os campos da tela, sem regravar a conta inteira (o histórico e uma baixa do Asaas no mesmo instante não se
     * perdem). Marcar como paga recebe o saldo com a forma da própria conta (origem EDICAO).
     */
    public ContaReceber atualizar(String id, ContaReceber dadosAtualizados) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        User quem = AuthContextHelper.currentUser();
        ContaReceber primeira = buscarPorId(id);

        if (dadosAtualizados.getPacienteId() != null
                && !dadosAtualizados.getPacienteId().equals(primeira.getPacienteId())) {
            pacienteRepository.findByIdAndClinicaId(dadosAtualizados.getPacienteId(), clinicaId)
                    .filter(Paciente::getAtivo)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente não encontrado."));
        }
        vinculos.procedimento(dadosAtualizados.getProcedimentoId(), primeira.getProcedimentoId(), clinicaId);
        // Convênio: ausente mantém, texto vazio remove, outro é validado (da clínica e ativo)
        String convenioPedido = dadosAtualizados.getConvenioId() == null ? null : dadosAtualizados.getConvenioId().trim();
        vinculos.convenioAtivo(convenioPedido, primeira.getConvenioId(), clinicaId);
        boolean vinculouConvenio = convenioPedido != null && !convenioPedido.isEmpty()
                && !convenioPedido.equals(primeira.getConvenioId());

        StatusFinanceiroEnum novoStatus = dadosAtualizados.getStatus();
        for (int tentativa = 1; tentativa <= TENTATIVAS; tentativa++) {
            ContaReceber atual = tentativa == 1 ? primeira : buscarPorId(id);
            Update u = new Update();
            if (dadosAtualizados.getPacienteId() != null) {
                u.set("pacienteId", dadosAtualizados.getPacienteId());
            }
            definir(u, "procedimentoId", dadosAtualizados.getProcedimentoId());
            definir(u, "descricao", dadosAtualizados.getDescricao());
            definir(u, "valorTotal", dadosAtualizados.getValorTotal());
            definir(u, "formaPagamento", dadosAtualizados.getFormaPagamento());
            u.set("numeroParcelas", dadosAtualizados.getNumeroParcelas() != null ? dadosAtualizados.getNumeroParcelas() : 1);
            definir(u, "dataVencimento", dadosAtualizados.getDataVencimento());
            definir(u, "observacoes", dadosAtualizados.getObservacoes());
            if (convenioPedido != null) {
                definir(u, "convenioId", convenioPedido.isEmpty() ? null : convenioPedido);
            }
            trocarDentista(u, dadosAtualizados.getDentistaId(), atual,
                    dadosAtualizados.getProcedimentoId() != null ? dadosAtualizados.getProcedimentoId() : atual.getProcedimentoId(), clinicaId);
            u.set("updatedAt", LocalDateTime.now());

            if (novoStatus != null) {
                if (novoStatus == StatusFinanceiroEnum.PAGO && atual.getStatus() != StatusFinanceiroEnum.PAGO) {
                    LocalDate hoje = FusoBrasil.hoje(relogio);
                    u.set("dataPagamento", hoje);
                    BigDecimal total = RecebimentosContaReceber.dinheiro(dadosAtualizados.getValorTotal());
                    BigDecimal falta = total.subtract(RecebimentosContaReceber.dinheiro(atual.getValorPago()));
                    if (falta.signum() > 0) {
                        u.set("valorPago", total.doubleValue());
                        u.push("recebimentos", recebimento(falta, dadosAtualizados.getFormaPagamento(),
                                dadosAtualizados.getFormaPagamento(), hoje, OrigemRecebimentoEnum.EDICAO, quem));
                    }
                } else if (novoStatus != StatusFinanceiroEnum.PAGO) {
                    u.unset("dataPagamento").unset("valorGlosado");
                }
                u.set("status", novoStatus);
            }
            if (mongoTemplate.updateFirst(RecebimentosContaReceber.comoFoiLida(atual), u, ContaReceber.class).getModifiedCount() > 0) {
                boolean saiuDoAberto = (novoStatus == StatusFinanceiroEnum.PAGO || novoStatus == StatusFinanceiroEnum.CANCELADO)
                        && novoStatus != atual.getStatus();
                boolean mudouOTotal = RecebimentosContaReceber.dinheiro(dadosAtualizados.getValorTotal())
                        .compareTo(RecebimentosContaReceber.dinheiro(atual.getValorTotal())) != 0;
                versoes.mudou(clinicaId);
                if (saiuDoAberto || mudouOTotal || vinculouConvenio) {
                    cobrancasAsaas.cancelarAbertaDaConta(clinicaId, id);
                }
                comissoes.conciliarContaSemFalhar(clinicaId, id);
                return buscarPorId(id);
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_ALTERADA_AO_MESMO_TEMPO);
    }

    /** A cobrança Asaas em aberto da conta apagada também é cancelada: senão o paciente ainda poderia pagá-la. */
    public void deletar(String id) {
        ContaReceber conta = buscarPorId(id);
        contaReceberRepository.delete(conta);
        versoes.mudou(conta.getClinicaId());
        cobrancasAsaas.cancelarAbertaDaConta(conta.getClinicaId(), conta.getId());
        comissoes.conciliarContaSemFalhar(conta.getClinicaId(), conta.getId());
    }

    /**
     * Dentista informado: o da clínica, com o retrato do percentual padrão dele. Sem dentista e com procedimento: herda o
     * dentista e o percentual do procedimento. O percentual nunca vem do corpo (só leitura no JSON).
     */
    private void definirDentista(ContaReceber conta, String clinicaId) {
        String dentistaId = conta.getDentistaId();
        if (dentistaId != null && !dentistaId.isBlank()) {
            RegraComissaoResolver.Resolvido r = RegraComissaoResolver.resolver(vinculos.dentistaDaClinica(dentistaId, clinicaId),
                    nomeDoProcedimento(conta.getProcedimentoId(), clinicaId));
            conta.setPercentualComissaoAplicado(r.percentual());
            conta.setValorFixoComissaoCentavos(r.valorFixo());
            conta.setOrigemPercentualComissao(r.origem());
            return;
        }
        conta.setDentistaId(null);
        if (conta.getProcedimentoId() != null && !conta.getProcedimentoId().isBlank()) {
            Query q = Query.query(Criteria.where("id").is(conta.getProcedimentoId()).and("clinicaId").is(clinicaId));
            q.fields().include("dentistaId", "percentualComissaoAplicado", "origemPercentualComissao", "valorFixoComissaoCentavos");
            Procedimento p = mongoTemplate.findOne(q, Procedimento.class);
            if (p != null && p.getDentistaId() != null && !p.getDentistaId().isBlank()) {
                conta.setDentistaId(p.getDentistaId());
                conta.setPercentualComissaoAplicado(p.getPercentualComissaoAplicado());
                conta.setOrigemPercentualComissao(p.getOrigemPercentualComissao());
                conta.setValorFixoComissaoCentavos(p.getValorFixoComissaoCentavos());
            }
        }
    }

    /** O nome do procedimento da conta, para a regra de comissão; conta avulsa não tem. */
    private NomeProcedimentoEnum nomeDoProcedimento(String procedimentoId, String clinicaId) {
        if (procedimentoId == null || procedimentoId.isBlank()) {
            return null;
        }
        Query q = Query.query(Criteria.where("id").is(procedimentoId).and("clinicaId").is(clinicaId));
        q.fields().include("nomeProcedimento");
        Procedimento p = mongoTemplate.findOne(q, Procedimento.class);
        return p == null ? null : p.getNomeProcedimento();
    }

    /**
     * Na edição: ausente mantém, texto vazio desvincula, outro dentista refaz o retrato do percentual pela regra do
     * procedimento que a conta terá depois da edição.
     */
    private void trocarDentista(Update u, String novo, ContaReceber atual, String procedimentoId, String clinicaId) {
        if (novo == null || novo.equals(atual.getDentistaId())) {
            return;
        }
        if (novo.isBlank()) {
            u.unset("dentistaId").unset("percentualComissaoAplicado").unset("origemPercentualComissao").unset("valorFixoComissaoCentavos");
            return;
        }
        RegraComissaoResolver.Resolvido r = RegraComissaoResolver.resolver(vinculos.dentistaDaClinica(novo, clinicaId),
                nomeDoProcedimento(procedimentoId, clinicaId));
        u.set("dentistaId", novo).set("origemPercentualComissao", r.origem());
        definir(u, "percentualComissaoAplicado", r.percentual());
        definir(u, "valorFixoComissaoCentavos", r.valorFixo());
    }

    static Recebimento recebimento(BigDecimal valor, FormaPagamentoEnum forma, FormaPagamentoEnum prevista, LocalDate dia,
                                           OrigemRecebimentoEnum origem, User quem) {
        return Recebimento.builder()
                .id(UUID.randomUUID().toString())
                .valor(valor.doubleValue())
                .valorLiquido(valor.doubleValue())
                .forma(forma)
                .formaPrevista(prevista)
                .data(dia)
                .origem(origem)
                .registradoPorUserId(quem.getId())
                .registradoPorNome(quem.getName())
                .registradoEm(LocalDateTime.now())
                .build();
    }

    /** Campo nulo sai do documento, como no save() de antes. */
    private static void definir(Update u, String campo, Object valor) {
        if (valor == null) {
            u.unset(campo);
        } else {
            u.set(campo, valor);
        }
    }

    static String real(BigDecimal valor) {
        return "R$ " + String.format(new Locale("pt", "BR"), "%,.2f", valor);
    }
}
