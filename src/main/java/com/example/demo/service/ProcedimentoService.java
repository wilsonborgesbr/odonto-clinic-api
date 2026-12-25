package com.example.demo.service;

import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.example.demo.model.Dentista;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.dto.ConvenioDTOs.ValorSugerido;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.ItemTabelaConvenio;
import com.example.demo.repository.ConvenioRepository;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.repository.ContaReceberRepository;
import com.example.demo.repository.OdontogramaRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.repository.ProcedimentoRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.Parcelamento;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Service
public class ProcedimentoService {

    @Autowired
    private ProcedimentoRepository procedimentoRepository;

    @Autowired
    private PacienteRepository pacienteRepository;

    @Autowired
    private ContaReceberRepository contaReceberRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private VersaoFinanceiroService versoes;

    public static final String MSG_PROCEDIMENTO_CANCELADO = "Procedimento cancelado não gera conta a receber.";
    public static final String MSG_PACIENTE_CONVENIO = "Paciente de convênio: o pagamento é pelo convênio, sem conta a receber.";
    static final String MSG_SELECIONE_PROCEDIMENTO = "Selecione o procedimento.";
    static final String ORIGEM_CONVENIO = "CONVENIO";
    static final String ORIGEM_PARTICULAR = "PARTICULAR";

    @Autowired
    private ConvenioRepository convenioRepository;
    public static final String MSG_SEM_VALOR = "Informe o valor do procedimento antes de gerar a conta a receber.";
    public static final String MSG_SEM_DATA = "Informe a data do primeiro vencimento.";
    public static final String MSG_JA_TEM_CONTA = "Este procedimento já tem conta a receber.";
    public static final String MSG_GERANDO_CONTAS = "As contas a receber deste procedimento já estão sendo geradas. Confira em alguns segundos.";
    static final String TRAVA_CONTAS = "geracaoContasReceberEm";
    static final String MSG_ALTERADO = "Este procedimento foi alterado por outra pessoa. Atualize a página e tente novamente.";
    private static final Duration TRAVA_EXPIRA = Duration.ofMinutes(1);

    @Autowired
    private OdontogramaRepository odontogramaRepository;

    @Autowired
    private VinculoClinicaValidator vinculos;

    @Autowired
    private ComissaoApuracao comissoes;

    public Procedimento criar(Procedimento procedimento) {
        String clinicaId = AuthContextHelper.currentClinicaId();

        var pacienteOpt = pacienteRepository.findByIdAndClinicaId(procedimento.getPacienteId(), clinicaId);
        if (pacienteOpt.isEmpty() || !Boolean.TRUE.equals(pacienteOpt.get().getAtivo())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente não encontrado.");
        }
        Paciente paciente = pacienteOpt.get();

        // Se veio um odontogramaId, valida que ele existe na mesma clínica e é do mesmo paciente
        if (procedimento.getOdontogramaId() != null && !procedimento.getOdontogramaId().isBlank()) {
            var odonto = odontogramaRepository
                    .findByIdAndClinicaId(procedimento.getOdontogramaId(), clinicaId);
            if (odonto.isEmpty() || !procedimento.getPacienteId().equals(odonto.get().getPacienteId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Odontograma vinculado inválido para este paciente.");
            }
        } else {
            procedimento.setOdontogramaId(null);
        }

        procedimento.setId(null);
        procedimento.setClinicaId(clinicaId);
        definirConvenio(procedimento, procedimento.getConvenioId(), paciente, clinicaId, null);
        if (procedimento.getValor() == null) {
            // Sem valor informado, vale o da tabela do convênio ou, sem convênio, o da tabela particular da clínica
            // (retrato: a tabela mudar depois não altera o procedimento)
            Long daTabela = (procedimento.getConvenioId() != null
                    ? itemDaTabela(procedimento.getConvenioId(), procedimento.getNomeProcedimento(), clinicaId)
                    : itemParticular(clinicaId, procedimento.getNomeProcedimento()))
                    .map(ItemTabelaConvenio::getValorCentavos).orElse(null);
            procedimento.setValor(daTabela == null ? null : daTabela / 100.0);
        }
        vincularDentista(procedimento, procedimento.getDentistaId(), clinicaId);
        // O Jackson preenche o campo direto, sem passar pelo setter: normaliza as faces aqui.
        procedimento.setFaces(procedimento.facesInformadas());

        if (procedimento.getStatus() == null) {
            procedimento.setStatus(StatusProcedimentoEnum.ORCADO);
        }
        if (procedimento.getSessaoAtual() == null) {
            procedimento.setSessaoAtual(1);
        }

        procedimento.setCreatedAt(LocalDateTime.now());
        procedimento.setUpdatedAt(LocalDateTime.now());

        Procedimento salvo = procedimentoRepository.save(procedimento);

        // Integração automática com Contas a Receber:
        // se o procedimento tem valor > 0, data de primeiro pagamento e o
        // paciente NÃO é conveniado, gera 1..N ContaReceber (uma por parcela)
        // com vencimentos mensais a partir da data escolhida.
        if (deveGerarContasReceber(salvo, paciente)) {
            gerarContasReceber(salvo, salvo.getDataPrimeiroPagamento());
        }
        gerarDoConvenioSeConcluido(salvo);

        return salvo;
    }

    private boolean deveGerarContasReceber(Procedimento p, Paciente paciente) {
        if (p.getValor() == null || p.getValor() <= 0) return false;
        if (p.getDataPrimeiroPagamento() == null) return false;
        // Procedimento de convênio: quem paga é o convênio (fatia 2), nunca uma conta do paciente
        if (p.getConvenioId() != null) return false;
        // Conveniado cobra via convênio — não geramos ContaReceber automática
        if (paciente.getTipoPaciente() != null
                && paciente.getTipoPaciente() == Paciente.TipoPaciente.CONVENIO) {
            return false;
        }
        return true;
    }

    /**
     * Gera as contas a receber de um procedimento que ainda não tem nenhuma (ex.: salvo sem a data do primeiro pagamento),
     * pela mesma regra da criação. Não depende do Asaas: é o fluxo manual. A data do pedido vale sobre a do procedimento;
     * se o procedimento não tinha data, ela passa a ser a informada.
     */
    public List<ContaReceber> gerarContasReceberDoProcedimento(String id, LocalDate primeiroVencimento) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        procedimentoRepository.findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Procedimento não encontrado."));

        // Trava curta no procedimento contra clique duplo. O índice único das parcelas geradas é a defesa final no banco.
        LocalDateTime minhaTrava = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        Query livre = Query.query(Criteria.where("id").is(id).and("clinicaId").is(clinicaId)
                .orOperator(Criteria.where(TRAVA_CONTAS).is(null), Criteria.where(TRAVA_CONTAS).lt(minhaTrava.minus(TRAVA_EXPIRA))));
        if (mongoTemplate.updateFirst(livre, new Update().set(TRAVA_CONTAS, minhaTrava), Procedimento.class).getModifiedCount() == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_GERANDO_CONTAS);
        }
        // Só solta a trava que é deste pedido: se ele demorar além da expiração, a de um pedido novo fica intacta
        Query minha = Query.query(Criteria.where("id").is(id).and("clinicaId").is(clinicaId).and(TRAVA_CONTAS).is(minhaTrava));
        try {
            return gerarComTrava(id, clinicaId, primeiroVencimento);
        } finally {
            mongoTemplate.updateFirst(minha, new Update().unset(TRAVA_CONTAS), Procedimento.class);
        }
    }

    /** Lê e valida já com a trava: um cancelamento ou troca de paciente que chegou antes dela vale. */
    private List<ContaReceber> gerarComTrava(String id, String clinicaId, LocalDate primeiroVencimento) {
        Procedimento p = procedimentoRepository.findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Procedimento não encontrado."));
        if (p.getStatus() == StatusProcedimentoEnum.CANCELADO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_PROCEDIMENTO_CANCELADO);
        }
        Paciente paciente = pacienteRepository.findByIdAndClinicaId(p.getPacienteId(), clinicaId)
                .filter(pac -> Boolean.TRUE.equals(pac.getAtivo()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente não encontrado."));
        // As contas particulares vieram da aprovação do orçamento
        if (p.getOrcamentoId() != null && p.getConvenioId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, doOrcamento(p));
        }
        if (p.getConvenioId() != null) {
            // Procedimento de convênio: a conta é da operadora, com o vencimento pelo prazo do convênio se não vier data
            if (p.getValor() == null || p.getValor() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_SEM_VALOR);
            }
            if (contaReceberRepository.existsByClinicaIdAndProcedimentoId(clinicaId, p.getId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_JA_TEM_CONTA);
            }
            try {
                return List.of(gerarContaDoConvenio(p, primeiroVencimento));
            } catch (DuplicateKeyException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_JA_TEM_CONTA);
            }
        }
        if (paciente.getTipoPaciente() == Paciente.TipoPaciente.CONVENIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_PACIENTE_CONVENIO);
        }
        if (p.getValor() == null || p.getValor() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_SEM_VALOR);
        }
        LocalDate data = primeiroVencimento != null ? primeiroVencimento : p.getDataPrimeiroPagamento();
        if (data == null) {
            throw new CampoInvalidoException("dataPrimeiroVencimento", MSG_SEM_DATA);
        }
        if (contaReceberRepository.existsByClinicaIdAndProcedimentoId(clinicaId, p.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_JA_TEM_CONTA);
        }
        List<ContaReceber> geradas;
        try {
            geradas = gerarContasReceber(p, data);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_JA_TEM_CONTA);
        }
        if (p.getDataPrimeiroPagamento() == null) {
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id).and("clinicaId").is(clinicaId)),
                    new Update().set("dataPrimeiroPagamento", data).set("updatedAt", LocalDateTime.now()), Procedimento.class);
        }
        return geradas;
    }

    /** Procedimento de convênio concluído e com valor: gera a conta da operadora uma vez (o índice único barra a segunda). */
    private void gerarDoConvenioSeConcluido(Procedimento p) {
        if (p.getConvenioId() == null || p.getStatus() != StatusProcedimentoEnum.CONCLUIDO || p.getValor() == null || p.getValor() <= 0
                || contaReceberRepository.existsByClinicaIdAndProcedimentoId(p.getClinicaId(), p.getId())) {
            return;
        }
        try {
            gerarContaDoConvenio(p, null);
        } catch (DuplicateKeyException e) {
            // Outro pedido já gerou a conta deste procedimento
        }
    }

    private ContaReceber gerarContaDoConvenio(Procedimento p, LocalDate vencimento) {
        Convenio c = convenioRepository.findByIdAndClinicaId(p.getConvenioId(), p.getClinicaId()).orElse(null);
        LocalDate base = p.getDataRealizacao() != null ? p.getDataRealizacao() : FusoBrasil.hoje();
        LocalDate dia = vencimento != null ? vencimento : base.plusDays(c == null ? Convenio.PRAZO_PADRAO_DIAS : c.prazoEmDias());
        ContaReceber cr = parcela(p, 0, 1, p.getValor(), dia);
        cr.setFormaPagamento(FormaPagamentoEnum.CONVENIO);
        cr.setTipoPagamento(TipoPagamentoProcedimentoEnum.A_VISTA);
        cr.setConvenioId(p.getConvenioId());
        if (c != null) {
            cr.setDescricao(cr.getDescricao() + " · " + c.getNome());
        }
        ContaReceber salva = contaReceberRepository.save(cr);
        versoes.mudou(p.getClinicaId());
        return salva;
    }

    private List<ContaReceber> gerarContasReceber(Procedimento p, LocalDate primeiroVencimento) {
        int parcelas = (p.getTipoPagamento() == TipoPagamentoProcedimentoEnum.PARCELADO
                && p.getNumeroParcelas() != null && p.getNumeroParcelas() > 1)
                ? p.getNumeroParcelas()
                : 1;

        double[] valores = Parcelamento.dividir(p.getValor(), parcelas);
        List<ContaReceber> geradas = new ArrayList<>();
        try {
            for (int i = 0; i < parcelas; i++) {
                geradas.add(contaReceberRepository.save(parcela(p, i, parcelas, valores[i], primeiroVencimento)));
            }
        } catch (DuplicateKeyException e) {
            // Outro pedido já gerou estas parcelas (índice único): desfaz as que este chegou a gravar
            contaReceberRepository.deleteAll(geradas);
            throw e;
        }
        versoes.mudou(p.getClinicaId());
        return geradas;
    }

    private static ContaReceber parcela(Procedimento p, int i, int parcelas, double valorParcela, LocalDate primeiroVencimento) {
        ContaReceber cr = new ContaReceber();
        cr.setClinicaId(p.getClinicaId());
        cr.setPacienteId(p.getPacienteId());
        cr.setProcedimentoId(p.getId());
        cr.setDescricao(parcelas > 1
                ? String.format("Procedimento %s · parcela %d/%d",
                        p.getNomeProcedimento() != null ? p.getNomeProcedimento().getLabel() : "",
                        i + 1, parcelas)
                : "Procedimento " + (p.getNomeProcedimento() != null ? p.getNomeProcedimento().getLabel() : ""));
        cr.setValorTotal(valorParcela);
        cr.setValorPago(0.0);
        cr.setFormaPagamento(p.getFormaPagamento() != null ? p.getFormaPagamento() : FormaPagamentoEnum.DINHEIRO);
        cr.setTipoPagamento(p.getTipoPagamento() != null
                ? p.getTipoPagamento()
                : TipoPagamentoProcedimentoEnum.A_VISTA);
        cr.setNumeroParcelas(parcelas);
        cr.setParcelaAtual(i + 1);
        cr.setDataVencimento(primeiroVencimento.plusMonths(i));
        cr.setStatus(StatusFinanceiroEnum.PENDENTE);
        cr.setCreatedAt(LocalDateTime.now());
        cr.setUpdatedAt(LocalDateTime.now());
        cr.setGeradaDoProcedimentoId(p.getId());
        cr.setDentistaId(p.getDentistaId());
        cr.setPercentualComissaoAplicado(p.getPercentualComissaoAplicado());
        cr.setOrigemPercentualComissao(p.getOrigemPercentualComissao());
        cr.setValorFixoComissaoCentavos(p.getValorFixoComissaoCentavos());
        return cr;
    }

    public List<Procedimento> listarTodos() {
        return procedimentoRepository.findByClinicaId(AuthContextHelper.currentClinicaId());
    }

    public List<Procedimento> listarPorPaciente(String pacienteId) {
        return procedimentoRepository.findByClinicaIdAndPacienteId(
                AuthContextHelper.currentClinicaId(), pacienteId);
    }

    public List<Procedimento> listarPorPacienteEStatus(String pacienteId, StatusProcedimentoEnum status) {
        return procedimentoRepository.findByClinicaIdAndPacienteIdAndStatus(
                AuthContextHelper.currentClinicaId(), pacienteId, status);
    }

    public Procedimento buscarPorId(String id) {
        return procedimentoRepository
                .findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Procedimento não encontrado."));
    }

    public Procedimento atualizar(String id, Procedimento dadosAtualizados) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        Procedimento procedimentoExistente = procedimentoRepository
                .findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Procedimento não encontrado."));

        // Lidos antes de qualquer mudança, inclusive a de paciente
        List<Object> doAprovado = camposDoOrcamento(procedimentoExistente);
        TipoPagamentoProcedimentoEnum tipoGravado = procedimentoExistente.getTipoPagamento();
        Integer parcelasGravadas = procedimentoExistente.getNumeroParcelas();

        if (dadosAtualizados.getPacienteId() != null && !procedimentoExistente.getPacienteId().equals(dadosAtualizados.getPacienteId())) {
            var pacienteOpt = pacienteRepository.findByIdAndClinicaId(dadosAtualizados.getPacienteId(), clinicaId);
            if (pacienteOpt.isEmpty() || !Boolean.TRUE.equals(pacienteOpt.get().getAtivo())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente não encontrado.");
            }
            procedimentoExistente.setPacienteId(dadosAtualizados.getPacienteId());
        }

        // Atualização de campos clínicos e administrativos
        NomeProcedimentoEnum nomeAntes = procedimentoExistente.getNomeProcedimento();
        procedimentoExistente.setNomeProcedimento(dadosAtualizados.getNomeProcedimento());
        procedimentoExistente.setDescricao(dadosAtualizados.getDescricao());
        procedimentoExistente.setDente(dadosAtualizados.getDente());
        if (dadosAtualizados.facesInformadas() != null) {
            procedimentoExistente.setFaces(dadosAtualizados.facesInformadas());
        }
        procedimentoExistente.setRegiao(dadosAtualizados.getRegiao());
        procedimentoExistente.setStatus(dadosAtualizados.getStatus());
        procedimentoExistente.setDataRealizacao(dadosAtualizados.getDataRealizacao());
        procedimentoExistente.setValor(dadosAtualizados.getValor());
        procedimentoExistente.setTipoPagamento(dadosAtualizados.getTipoPagamento());
        // Ausente mantém a atual: a tela que ainda não manda o campo não apaga a forma prevista
        if (dadosAtualizados.getFormaPagamento() != null) {
            procedimentoExistente.setFormaPagamento(dadosAtualizados.getFormaPagamento());
        }
        procedimentoExistente.setNumeroParcelas(dadosAtualizados.getNumeroParcelas());
        procedimentoExistente.setDataPrimeiroPagamento(dadosAtualizados.getDataPrimeiroPagamento());
        procedimentoExistente.setNumeroDeSessoes(dadosAtualizados.getNumeroDeSessoes());
        procedimentoExistente.setSessaoAtual(dadosAtualizados.getSessaoAtual());
        procedimentoExistente.setObservacoesTecnicas(dadosAtualizados.getObservacoesTecnicas());

        // Vínculo com odontograma: ausente (null) mantém o atual; texto vazio desfaz; id informado é validado
        String novoOdontogramaId = dadosAtualizados.getOdontogramaId();
        if (novoOdontogramaId != null) {
            if (novoOdontogramaId.isBlank()) {
                procedimentoExistente.setOdontogramaId(null);
            } else {
                var odonto = odontogramaRepository.findByIdAndClinicaId(novoOdontogramaId, clinicaId);
                if (odonto.isEmpty()
                        || !procedimentoExistente.getPacienteId().equals(odonto.get().getPacienteId())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Odontograma vinculado inválido para este paciente.");
                }
                procedimentoExistente.setOdontogramaId(novoOdontogramaId);
            }
        }

        // Convênio: ausente (null) mantém; texto vazio remove; paciente de convênio sem convênio recebe o dele
        // No procedimento de orçamento, o convênio do paciente não é atribuído sozinho
        if (dadosAtualizados.getConvenioId() != null
                || (procedimentoExistente.getConvenioId() == null && procedimentoExistente.getOrcamentoId() == null)) {
            Paciente dono = pacienteRepository.findByIdAndClinicaId(procedimentoExistente.getPacienteId(), clinicaId).orElse(null);
            definirConvenio(procedimentoExistente, dadosAtualizados.getConvenioId(), dono, clinicaId, procedimentoExistente.getConvenioId());
        }

        // Dentista: ausente (null) mantém; texto vazio desvincula; outro dentista refaz o retrato do percentual
        String dentistaAntes = procedimentoExistente.getDentistaId();
        Double percentualAntes = procedimentoExistente.getPercentualComissaoAplicado();
        Long fixoAntes = procedimentoExistente.getValorFixoComissaoCentavos();
        OrigemPercentualEnum origemAntes = procedimentoExistente.getOrigemPercentualComissao();
        if (dadosAtualizados.getDentistaId() != null && !dadosAtualizados.getDentistaId().equals(dentistaAntes)) {
            vincularDentista(procedimentoExistente, dadosAtualizados.getDentistaId(), clinicaId);
        } else if (nomeAntes != procedimentoExistente.getNomeProcedimento()) {
            refazerPelaRegra(procedimentoExistente, clinicaId);
        }

        // Atualiza a data de modificação
        procedimentoExistente.setUpdatedAt(LocalDateTime.now());

        // A tela reenvia o formulário inteiro: só é recusado o valor diferente do gravado
        if (procedimentoExistente.getOrcamentoId() != null
                && !doAprovado.equals(camposDoOrcamento(procedimentoExistente))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, doOrcamento(procedimentoExistente));
        }
        if (procedimentoExistente.getOrcamentoId() != null) {
            // A comparação aceita o que a tela omite; o gravado pela aprovação continua como estava
            procedimentoExistente.setTipoPagamento(tipoGravado);
            procedimentoExistente.setNumeroParcelas(parcelasGravadas);
        }

        // Condicionada ao vínculo lido, sem inserir: não apaga o que uma aprovação gravou nem recria o que ela removeu
        Query lido = Query.query(Criteria.where("id").is(id).and("clinicaId").is(clinicaId)
                .and("orcamentoId").is(procedimentoExistente.getOrcamentoId()));
        if (mongoTemplate.findAndReplace(lido, procedimentoExistente) == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_ALTERADO);
        }
        Procedimento salvo = procedimentoExistente;
        if (!java.util.Objects.equals(dentistaAntes, salvo.getDentistaId())
                || !java.util.Objects.equals(percentualAntes, salvo.getPercentualComissaoAplicado())
                || !java.util.Objects.equals(fixoAntes, salvo.getValorFixoComissaoCentavos())
                || origemAntes != salvo.getOrigemPercentualComissao()) {
            levarDentistaParaAsContas(salvo);
        }
        gerarDoConvenioSeConcluido(salvo);
        comissoes.conciliarProcedimentoSemFalhar(clinicaId, salvo.getId());
        return salvo;
    }

    private static String doOrcamento(Procedimento p) {
        return "Este procedimento faz parte do orçamento " + p.getOrcamentoNumero() + ".";
    }

    /**
     * O que a aprovação definiu e a edição não muda. A tela não envia parcelas no pagamento à vista, então tipo vazio
     * vale "à vista" e parcelas vazias valem 1.
     */
    private static List<Object> camposDoOrcamento(Procedimento p) {
        return java.util.Arrays.asList(p.getPacienteId(), p.getNomeProcedimento(),
                p.getValor() == null ? null : Math.round(p.getValor() * 100), p.getConvenioId(),
                p.getTipoPagamento() == null ? TipoPagamentoProcedimentoEnum.A_VISTA : p.getTipoPagamento(),
                p.getFormaPagamento(), p.getNumeroParcelas() == null ? 1 : p.getNumeroParcelas(), p.getDataPrimeiroPagamento());
    }

    /** Convênio da clínica (validado); sem ele, o paciente de convênio dá o dele. O valor nunca é recalculado aqui. */
    private void definirConvenio(Procedimento p, String pedido, Paciente paciente, String clinicaId, String atual) {
        String id = pedido == null || pedido.isBlank() ? null : pedido.trim();
        if (id == null && paciente != null && paciente.getTipoPaciente() == Paciente.TipoPaciente.CONVENIO
                && paciente.getConvenioId() != null && !paciente.getConvenioId().isBlank()) {
            // O do paciente só vale se ainda existe e está ativo: cadastro antigo não trava o lançamento
            id = ativo(paciente.getConvenioId(), clinicaId).map(Convenio::getId).orElse(null);
        } else if (id != null && !id.equals(atual)) {
            // Vínculo novo: da clínica e ativo. O convênio que o procedimento já tinha continua, mesmo inativo
            vinculos.convenioAtivo(id, atual, clinicaId);
        }
        p.setConvenioId(id);
    }

    private java.util.Optional<Convenio> ativo(String convenioId, String clinicaId) {
        return convenioRepository.findByIdAndClinicaId(convenioId, clinicaId).filter(c -> Boolean.TRUE.equals(c.getAtivo()));
    }

    private java.util.Optional<ItemTabelaConvenio> itemDaTabela(String convenioId, NomeProcedimentoEnum nome, String clinicaId) {
        if (nome == null) {
            return java.util.Optional.empty();
        }
        return convenioRepository.findByIdAndClinicaId(convenioId, clinicaId).stream()
                .flatMap(c -> c.getTabelaValores().stream()).filter(i -> i.getNomeProcedimento() == nome).findFirst();
    }

    private java.util.Optional<ItemTabelaConvenio> itemParticular(String clinicaId, NomeProcedimentoEnum nome) {
        if (nome == null) {
            return java.util.Optional.empty();
        }
        Query q = Query.query(Criteria.where("id").is(clinicaId));
        q.fields().include("tabelaValoresParticular");
        com.example.demo.model.Clinica c = mongoTemplate.findOne(q, com.example.demo.model.Clinica.class);
        return c == null || c.getTabelaValoresParticular() == null ? java.util.Optional.empty()
                : c.getTabelaValoresParticular().stream().filter(i -> i.getNomeProcedimento() == nome).findFirst();
    }

    /**
     * Valor para a ficha preencher: com convênio, o da tabela dele; sem convênio (ou {@code particular}), o da tabela
     * particular da clínica. Fora da tabela, os campos de valor vêm nulos.
     */
    public ValorSugerido valorSugerido(String pacienteId, String nomeProcedimento, String convenioId) {
        return valorSugerido(pacienteId, nomeProcedimento, convenioId, false);
    }

    public ValorSugerido valorSugerido(String pacienteId, String nomeProcedimento, String convenioId, boolean particular) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        Paciente paciente = (pacienteId == null || pacienteId.isBlank() ? java.util.Optional.<Paciente>empty()
                : pacienteRepository.findByIdAndClinicaId(pacienteId, clinicaId))
                .filter(pac -> Boolean.TRUE.equals(pac.getAtivo()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente não encontrado."));
        NomeProcedimentoEnum nome;
        try {
            nome = nomeProcedimento == null || nomeProcedimento.isBlank() ? null : NomeProcedimentoEnum.valueOf(nomeProcedimento.trim());
        } catch (IllegalArgumentException e) {
            nome = null;
        }
        if (nome == null) {
            throw new CampoInvalidoException("nomeProcedimento", MSG_SELECIONE_PROCEDIMENTO);
        }
        Convenio c;
        if (particular) {
            c = null;
        } else if (convenioId != null && !convenioId.isBlank()) {
            c = convenioRepository.findByIdAndClinicaId(convenioId.trim(), clinicaId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Convênio não encontrado."));
        } else {
            // Herdado do paciente: inexistente ou inativo é tratado como sem convênio, sem erro
            boolean usaDoPaciente = paciente.getConvenioId() != null && !paciente.getConvenioId().isBlank()
                    && (paciente.getTipoPaciente() == Paciente.TipoPaciente.CONVENIO || paciente.getTipoPaciente() == Paciente.TipoPaciente.MISTO);
            c = usaDoPaciente ? ativo(paciente.getConvenioId(), clinicaId).orElse(null) : null;
        }
        if (c == null) {
            Query q = Query.query(Criteria.where("id").is(clinicaId));
            q.fields().include("tabelaValoresParticular", "tabelaParticularVigenteDesde");
            com.example.demo.model.Clinica clinica = mongoTemplate.findOne(q, com.example.demo.model.Clinica.class);
            NomeProcedimentoEnum procurado = nome;
            ItemTabelaConvenio item = clinica == null || clinica.getTabelaValoresParticular() == null ? null
                    : clinica.getTabelaValoresParticular().stream().filter(i -> i.getNomeProcedimento() == procurado).findFirst().orElse(null);
            return item == null ? new ValorSugerido(null, null, nome, null, null, null, null)
                    : new ValorSugerido(null, null, nome, item.getValorCentavos(), item.getCodigoTuss(), clinica.getTabelaParticularVigenteDesde(),
                            ORIGEM_PARTICULAR);
        }
        NomeProcedimentoEnum procurado = nome;
        // Convênio inativo não sugere valor (não aceita lançamento novo)
        ItemTabelaConvenio item = !Boolean.TRUE.equals(c.getAtivo()) ? null
                : c.getTabelaValores().stream().filter(i -> i.getNomeProcedimento() == procurado).findFirst().orElse(null);
        return new ValorSugerido(c.getId(), c.getNome(), nome, item == null ? null : item.getValorCentavos(),
                item == null ? null : item.getCodigoTuss(), item == null ? null : c.getTabelaVigenteDesde(), item == null ? null : ORIGEM_CONVENIO);
    }

    /** Vazio desvincula; um dentista da clínica é vinculado com o retrato do percentual que as regras dele dão. */
    private void vincularDentista(Procedimento p, String dentistaId, String clinicaId) {
        if (dentistaId == null || dentistaId.isBlank()) {
            p.setDentistaId(null);
            p.setPercentualComissaoAplicado(null);
            p.setValorFixoComissaoCentavos(null);
            p.setOrigemPercentualComissao(null);
            return;
        }
        p.setDentistaId(dentistaId);
        retratar(p, RegraComissaoResolver.resolver(vinculos.dentistaDaClinica(dentistaId, clinicaId), p.getNomeProcedimento()));
    }

    /**
     * Novo nome com o mesmo dentista: refaz o retrato pela regra do novo procedimento. Só quando o dentista tem regras;
     * ajuste manual e retrato antigo com valor gravado (origem desconhecida, pode ter sido manual) ficam como estão.
     */
    private void refazerPelaRegra(Procedimento p, String clinicaId) {
        OrigemPercentualEnum origem = p.getOrigemPercentualComissao();
        if (p.getDentistaId() == null || p.getDentistaId().isBlank() || origem == OrigemPercentualEnum.MANUAL
                || (origem == null && (p.getPercentualComissaoAplicado() != null || p.getValorFixoComissaoCentavos() != null))) {
            return;
        }
        Dentista d = mongoTemplate.findOne(
                Query.query(Criteria.where("id").is(p.getDentistaId()).and("clinicaId").is(clinicaId)), Dentista.class);
        if (d == null || !RegraComissaoResolver.temRegras(d)) {
            return;
        }
        retratar(p, RegraComissaoResolver.resolver(d, p.getNomeProcedimento()));
    }

    private static void retratar(Procedimento p, RegraComissaoResolver.Resolvido r) {
        p.setPercentualComissaoAplicado(r.percentual());
        p.setValorFixoComissaoCentavos(r.valorFixo());
        p.setOrigemPercentualComissao(r.origem());
    }

    /** As contas a receber do procedimento acompanham o dentista e o percentual; o que já foi fechado não muda. */
    private void levarDentistaParaAsContas(Procedimento p) {
        Update u = new Update();
        if (p.getDentistaId() == null) {
            u.unset("dentistaId");
        } else {
            u.set("dentistaId", p.getDentistaId());
        }
        ComissaoService.retrato(u, p.getPercentualComissaoAplicado(), p.getValorFixoComissaoCentavos(), p.getOrigemPercentualComissao());
        mongoTemplate.updateMulti(Query.query(Criteria.where("clinicaId").is(p.getClinicaId()).and("procedimentoId").is(p.getId())),
                u, ContaReceber.class);
    }

    public void deletar(String id) {
        Procedimento proc = procedimentoRepository
                .findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Procedimento não encontrado."));
        if (proc.getOrcamentoId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, doOrcamento(proc));
        }
        if (mongoTemplate.remove(Query.query(Criteria.where("id").is(proc.getId()).and("clinicaId").is(proc.getClinicaId())
                .and("orcamentoId").is(null)), Procedimento.class).getDeletedCount() == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_ALTERADO);
        }
        comissoes.conciliarProcedimentoSemFalhar(proc.getClinicaId(), proc.getId());
    }
}
