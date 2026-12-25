package com.example.demo.service;

import com.example.demo.dto.ProcedimentoAprovadoDTO;
import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoAgendamentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.googlecalendar.AgendamentoSincronizacaoEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Dentista;
import com.example.demo.model.Orcamento;
import com.example.demo.model.Procedimento;
import com.example.demo.repository.AgendamentoRepository;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.security.AuthContextHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class AgendamentoService {

    private static final Logger log = LoggerFactory.getLogger(AgendamentoService.class);

    private static final Pattern DIA_ISO = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    @Autowired
    private AgendamentoRepository agendamentoRepository;

    @Autowired
    private org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;

    @Autowired
    private PacienteRepository pacienteRepository;

    @Autowired
    private DentistaRepository dentistaRepository;

    @Autowired
    private ProcedimentoService procedimentoService;

    @Autowired
    private VinculoClinicaValidator vinculos;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    public Agendamento criar(Agendamento agendamento) {
        String clinicaId = AuthContextHelper.currentClinicaId();

        pacienteRepository.findByIdAndClinicaId(agendamento.getPacienteId(), clinicaId)
                .filter(p -> Boolean.TRUE.equals(p.getAtivo()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Paciente não encontrado."));

        dentistaRepository.findByIdAndClinicaId(agendamento.getDentistaId(), clinicaId)
                .filter(d -> Boolean.TRUE.equals(d.getAtivo()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dentista não encontrado."));

        vinculos.procedimento(agendamento.getProcedimentoId(), null, clinicaId);
        Procedimento escolhido = doPaciente(agendamento.getProcedimentoId(), agendamento.getPacienteId(), clinicaId);
        aindaExiste(escolhido, agendamento.getProcedimentoId());

        List<Agendamento> conflitos = agendamentoRepository.findConflitos(
                clinicaId,
                agendamento.getDentistaId(),
                agendamento.getDataHoraInicio(),
                agendamento.getDataHoraFim()
        );

        if (!conflitos.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dentista já possui agendamento neste horário.");
        }

        agendamento.setId(null);
        agendamento.setClinicaId(clinicaId);
        agendamento.setStatus(StatusAgendamentoEnum.AGENDADO);
        agendamento.setCreatedAt(LocalDateTime.now());
        agendamento.setUpdatedAt(LocalDateTime.now());

        if (agendamento.getTipoAgendamento() == null) {
            agendamento.setTipoAgendamento(TipoAgendamentoEnum.AVALIACAO);
        }

        // Antes de gravar a consulta: se uma correção removeu o procedimento, nada é criado
        marcarAprovadoComoAgendado(escolhido);

        Agendamento salvo = gravarMarcada(agendamento, escolhido, clinicaId);
        repetirMarcacao(salvo, escolhido);

        // Integração: agendamento tipo PROCEDIMENTO gera Procedimento automático.
        if (salvo.getTipoAgendamento() == TipoAgendamentoEnum.PROCEDIMENTO
                && salvo.getNomeProcedimento() != null
                && salvo.getProcedimentoId() == null) {
            Procedimento proc = new Procedimento();
            proc.setPacienteId(salvo.getPacienteId());
            proc.setDentistaId(salvo.getDentistaId());
            proc.setNomeProcedimento(salvo.getNomeProcedimento());
            proc.setStatus(StatusProcedimentoEnum.AGENDADO);
            proc.setDataRealizacao(salvo.getDataHoraInicio().toLocalDate());
            proc.setNumeroDeSessoes(1);
            proc.setSessaoAtual(1);
            proc.setValor(salvo.getValor());
            proc.setTipoPagamento(salvo.getTipoPagamento());
            proc.setFormaPagamento(salvo.getFormaPagamento());
            proc.setNumeroParcelas(salvo.getNumeroParcelas());
            proc.setDataPrimeiroPagamento(salvo.getDataPrimeiroPagamento());

            Procedimento procSalvo = procedimentoService.criar(proc);
            salvo.setProcedimentoId(procSalvo.getId());
            salvo = agendamentoRepository.save(salvo);
        }

        publicarSincronizacao(salvo, AgendamentoSincronizacaoEvent.Tipo.CRIADO);
        return salvo;
    }

    static final String MSG_PROCEDIMENTO_DE_OUTRO = "Este procedimento não é deste paciente.";
    static final String MSG_APROVACAO_PENDENTE =
            "A aprovação deste procedimento ainda está em andamento ou em correção. Confira o orçamento.";

    /** Os aprovados do paciente que ainda podem ter consulta: nem concluídos nem cancelados. */
    public List<ProcedimentoAprovadoDTO> procedimentosAprovados(String pacienteId) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        pacienteRepository.findByIdAndClinicaId(pacienteId, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente não encontrado."));
        List<Procedimento> aprovados = mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(clinicaId)
                .and("pacienteId").is(pacienteId).and("aprovadoEm").ne(null)
                .and("status").nin(StatusProcedimentoEnum.CONCLUIDO, StatusProcedimentoEnum.CANCELADO)), Procedimento.class);
        Set<String> pendentes = orcamentosPendentes(clinicaId,
                aprovados.stream().map(Procedimento::getOrcamentoId).filter(Objects::nonNull).toList());
        Map<String, String> dentistas = mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(clinicaId).and("id")
                        .in(aprovados.stream().map(Procedimento::getDentistaId).filter(Objects::nonNull).toList())), Dentista.class)
                .stream().collect(Collectors.toMap(Dentista::getId, d -> Objects.toString(d.getNomeCompleto(), "")));
        return aprovados.stream().filter(p -> !pendentes.contains(p.getOrcamentoId()))
                .map(p -> new ProcedimentoAprovadoDTO(p.getId(), p.getNomeProcedimento(), p.getDente(), p.getDentistaId(),
                        p.getDentistaId() == null ? null : dentistas.get(p.getDentistaId())))
                .toList();
    }

    /** O procedimento escolhido precisa ser do paciente da consulta. Sem procedimento, nada a conferir. */
    private Procedimento doPaciente(String procedimentoId, String pacienteId, String clinicaId) {
        Procedimento p = ler(procedimentoId, clinicaId);
        if (p != null && !Objects.equals(p.getPacienteId(), pacienteId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_PROCEDIMENTO_DE_OUTRO);
        }
        return p;
    }

    /** Removido entre a validação e a leitura (desfazer no mesmo instante): a consulta não pode apontar para ele. */
    private static void aindaExiste(Procedimento p, String pedido) {
        if (p == null && pedido != null && !pedido.isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_APROVACAO_PENDENTE);
        }
    }

    /** O aprovado que ainda está "Orçado" passa a "Agendado". Os demais procedimentos não mudam. */
    private void marcarAprovadoComoAgendado(Procedimento p) {
        if (p == null || p.getAprovadoEm() == null) {
            return;
        }
        if (p.getOrcamentoId() != null && !orcamentosPendentes(p.getClinicaId(), List.of(p.getOrcamentoId())).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_APROVACAO_PENDENTE);
        }
        Query mesmo = Query.query(Criteria.where("id").is(p.getId()).and("clinicaId").is(p.getClinicaId()));
        long marcados = mongoTemplate.updateFirst(
                Query.of(mesmo).addCriteria(Criteria.where("status").is(StatusProcedimentoEnum.ORCADO).and("aprovadoEm").ne(null)),
                new Update().set("status", StatusProcedimentoEnum.AGENDADO).set("updatedAt", LocalDateTime.now()),
                Procedimento.class).getMatchedCount();
        if (marcados == 0 && !mongoTemplate.exists(mesmo, Procedimento.class)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_APROVACAO_PENDENTE);
        }
    }

    private Procedimento ler(String procedimentoId, String clinicaId) {
        if (procedimentoId == null || procedimentoId.isBlank()) {
            return null;
        }
        return mongoTemplate.findOne(Query.query(Criteria.where("id").is(procedimentoId).and("clinicaId").is(clinicaId)),
                Procedimento.class);
    }

    /** Se a consulta não for gravada, o procedimento marcado para ela volta. */
    private Agendamento gravarMarcada(Agendamento consulta, Procedimento marcado, String clinicaId) {
        try {
            return agendamentoRepository.save(consulta);
        } catch (RuntimeException e) {
            if (marcado != null) {
                devolverSeSemConsulta(marcado.getId(), clinicaId);
            }
            throw e;
        }
    }

    /**
     * Depois de criar: o cancelamento de outra consulta pode ter devolvido o procedimento no intervalo, ou uma correção
     * pode tê-lo removido. No segundo caso a consulta não fica.
     */
    private void repetirMarcacao(Agendamento consulta, Procedimento p) {
        if (p == null || p.getAprovadoEm() == null) {
            return;
        }
        remarcar(p);
        if (ler(p.getId(), p.getClinicaId()) == null) {
            agendamentoRepository.delete(consulta);
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_APROVACAO_PENDENTE);
        }
    }

    private void remarcar(Procedimento p) {
        if (p.getAprovadoEm() != null) {
            mudarSituacao(p.getId(), p.getClinicaId(), StatusProcedimentoEnum.ORCADO, StatusProcedimentoEnum.AGENDADO);
        }
    }

    /**
     * O aprovado "Agendado" sem nenhuma consulta que não esteja cancelada volta a "Orçado"
     * (docs/plano-orcamento-paciente.md, seção 5.7). Os demais procedimentos e situações não mudam.
     */
    private void devolverSeSemConsulta(String procedimentoId, String clinicaId) {
        if (procedimentoId == null || procedimentoId.isBlank() || temConsulta(procedimentoId, clinicaId)) {
            return;
        }
        boolean devolvido = mudarSituacao(procedimentoId, clinicaId, StatusProcedimentoEnum.AGENDADO,
                StatusProcedimentoEnum.ORCADO);
        // Outra consulta pode ter sido criada entre a conferência e a gravação
        if (devolvido && temConsulta(procedimentoId, clinicaId)) {
            mudarSituacao(procedimentoId, clinicaId, StatusProcedimentoEnum.ORCADO, StatusProcedimentoEnum.AGENDADO);
        }
    }

    private boolean temConsulta(String procedimentoId, String clinicaId) {
        return mongoTemplate.exists(Query.query(Criteria.where("clinicaId").is(clinicaId).and("procedimentoId").is(procedimentoId)
                .and("status").ne(StatusAgendamentoEnum.CANCELADO)), Agendamento.class);
    }

    /** Só procedimento aprovado em orçamento, e só se estiver na situação esperada. */
    private boolean mudarSituacao(String id, String clinicaId, StatusProcedimentoEnum de, StatusProcedimentoEnum para) {
        return mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(id).and("clinicaId").is(clinicaId)
                        .and("aprovadoEm").ne(null).and("status").is(de)),
                new Update().set("status", para).set("updatedAt", LocalDateTime.now()), Procedimento.class).getMatchedCount() > 0;
    }

    /** Dos orçamentos informados, os que ainda estão sendo aprovados ou corrigidos. */
    private Set<String> orcamentosPendentes(String clinicaId, List<String> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(clinicaId).and("id").in(ids).and("status")
                        .in(StatusOrcamentoEnum.APROVANDO, StatusOrcamentoEnum.DESFAZENDO)), Orcamento.class)
                .stream().map(Orcamento::getId).collect(Collectors.toSet());
    }

    /** Avisa a integração com o Google Calendar (assíncrona); falha de publicação nunca derruba o agendamento. */
    private void publicarSincronizacao(Agendamento agendamento, AgendamentoSincronizacaoEvent.Tipo tipo) {
        try {
            eventPublisher.publishEvent(new AgendamentoSincronizacaoEvent(
                    agendamento.getClinicaId(), agendamento.getId(), tipo));
        } catch (RuntimeException e) {
            log.error("Não foi possível publicar a sincronização do agendamento {}: {}", agendamento.getId(), e.getMessage());
        }
    }

    public Page<Agendamento> listarTodos(Pageable pageable) {
        return listarTodos(pageable, null, null);
    }

    /**
     * {@code de} e {@code ate} são dias (AAAA-MM-DD) do calendário da clínica, ambos inclusivos. Os horários dos
     * agendamentos são horário de parede de São Paulo (LocalDateTime), então o dia vai de 00:00 até 24:00 sem
     * conversão de fuso. Qualquer um dos dois pode faltar.
     */
    public Page<Agendamento> listarTodos(Pageable pageable, String de, String ate) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDate inicio = lerDia("de", "Data inicial inválida. Use o formato AAAA-MM-DD.", de);
        LocalDate fim = lerDia("ate", "Data final inválida. Use o formato AAAA-MM-DD.", ate);

        if (inicio != null && fim != null && fim.isBefore(inicio)) {
            throw new CampoInvalidoException("ate", "A data final não pode ser anterior à data inicial.");
        }
        if (inicio == null && fim == null) {
            return agendamentoRepository.findByClinicaId(clinicaId, pageable);
        }
        if (fim == null) {
            return agendamentoRepository.findAPartirDe(clinicaId, inicio.atStartOfDay(), pageable);
        }
        LocalDateTime fimExclusivo = fim.plusDays(1).atStartOfDay();
        if (inicio == null) {
            return agendamentoRepository.findAte(clinicaId, fimExclusivo, pageable);
        }
        return agendamentoRepository.findPorPeriodo(clinicaId, inicio.atStartOfDay(), fimExclusivo, pageable);
    }

    private static LocalDate lerDia(String campo, String mensagem, String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        String texto = valor.trim();
        if (!DIA_ISO.matcher(texto).matches()) {
            throw new CampoInvalidoException(campo, mensagem);
        }
        try {
            return LocalDate.parse(texto);
        } catch (DateTimeParseException e) {
            throw new CampoInvalidoException(campo, mensagem);
        }
    }

    public List<Agendamento> listarPorPaciente(String pacienteId) {
        return agendamentoRepository.findByClinicaIdAndPacienteId(
                AuthContextHelper.currentClinicaId(), pacienteId);
    }

    public List<Agendamento> listarPorDentista(String dentistaId) {
        return agendamentoRepository.findByClinicaIdAndDentistaId(
                AuthContextHelper.currentClinicaId(), dentistaId);
    }

    public List<Agendamento> listarPorStatus(StatusAgendamentoEnum status) {
        return agendamentoRepository.findByClinicaIdAndStatus(
                AuthContextHelper.currentClinicaId(), status);
    }

    public Agendamento buscarPorId(String id) {
        return agendamentoRepository.findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agendamento não encontrado."));
    }

    static final String MSG_CONFIRMACAO_STATUS = "A confirmação só pode ser enviada para agendamentos com status Agendado.";

    /** Registra que a confirmação foi enviada pelo WhatsApp; só com status AGENDADO; idempotente. Não muda o status. */
    public Agendamento registrarConfirmacaoEnviada(String id) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        var resultado = mongoTemplate.updateFirst(
                org.springframework.data.mongodb.core.query.Query.query(org.springframework.data.mongodb.core.query.Criteria.where("id").is(id)
                        .and("clinicaId").is(clinicaId).and("status").is(StatusAgendamentoEnum.AGENDADO)),
                new org.springframework.data.mongodb.core.query.Update()
                        .set("confirmacaoEnviadaEm", LocalDateTime.now(com.example.demo.util.FusoBrasil.ZONA))
                        .set("confirmacaoEnviadaPor", AuthContextHelper.currentUser().getName()),
                Agendamento.class);
        Agendamento agendamento = agendamentoRepository.findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agendamento não encontrado."));
        if (resultado.getMatchedCount() == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CONFIRMACAO_STATUS);
        }
        return agendamento;
    }

    public Agendamento atualizar(String id, Agendamento dadosAtualizados) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        Agendamento existente = agendamentoRepository
                .findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agendamento não encontrado."));

        vinculos.paciente(dadosAtualizados.getPacienteId(), existente.getPacienteId(), clinicaId);
        vinculos.dentista(dadosAtualizados.getDentistaId(), existente.getDentistaId(), clinicaId);
        vinculos.procedimento(dadosAtualizados.getProcedimentoId(), existente.getProcedimentoId(), clinicaId);
        String anterior = existente.getProcedimentoId();
        boolean estavaCancelada = existente.getStatus() == StatusAgendamentoEnum.CANCELADO;
        boolean cancelada = dadosAtualizados.getStatus() == StatusAgendamentoEnum.CANCELADO;
        boolean mudouProcedimento = !Objects.equals(dadosAtualizados.getProcedimentoId(), anterior);
        Procedimento marcado = null;
        Procedimento escolhido = null;
        if (mudouProcedimento) {
            escolhido = doPaciente(dadosAtualizados.getProcedimentoId(), dadosAtualizados.getPacienteId(), clinicaId);
            if (!cancelada) {
                aindaExiste(escolhido, dadosAtualizados.getProcedimentoId());
                marcado = escolhido;
            }
        } else {
            // Mesmo procedimento: a tela atual reenvia o id. Só o aprovado exige que o paciente continue o dele
            Procedimento ligado = ler(anterior, clinicaId);
            if (ligado != null && ligado.getAprovadoEm() != null
                    && !Objects.equals(dadosAtualizados.getPacienteId(), existente.getPacienteId())) {
                doPaciente(anterior, dadosAtualizados.getPacienteId(), clinicaId);
            }
            if (estavaCancelada && !cancelada) {
                marcado = ligado;
            }
        }
        marcarAprovadoComoAgendado(marcado);

        existente.setPacienteId(dadosAtualizados.getPacienteId());
        existente.setDentistaId(dadosAtualizados.getDentistaId());
        existente.setProcedimentoId(dadosAtualizados.getProcedimentoId());
        // O cartão da agenda e o evento do Google mostram o nome: ele acompanha a troca
        if (mudouProcedimento) {
            existente.setNomeProcedimento(escolhido == null ? null : escolhido.getNomeProcedimento());
            if (escolhido != null) {
                existente.setTipoAgendamento(TipoAgendamentoEnum.PROCEDIMENTO);
            }
        }
        if (!java.util.Objects.equals(existente.getDataHoraInicio(), dadosAtualizados.getDataHoraInicio())) {
            // A mensagem enviada citava o horário antigo
            existente.setConfirmacaoEnviadaEm(null);
            existente.setConfirmacaoEnviadaPor(null);
        }
        existente.setDataHoraInicio(dadosAtualizados.getDataHoraInicio());
        existente.setDataHoraFim(dadosAtualizados.getDataHoraFim());
        existente.setStatus(dadosAtualizados.getStatus());
        existente.setObservacoes(dadosAtualizados.getObservacoes());
        existente.setUpdatedAt(LocalDateTime.now());

        Agendamento salvo = gravarMarcada(existente, marcado, clinicaId);
        if (marcado != null) {
            remarcar(marcado);
        }
        // Cancelou ou trocou de procedimento: o que deixou de ter consulta volta a "Orçado"
        if (!estavaCancelada && (mudouProcedimento || cancelada)) {
            devolverSeSemConsulta(anterior, clinicaId);
        }
        publicarSincronizacao(salvo, salvo.getStatus() == StatusAgendamentoEnum.CANCELADO
                ? AgendamentoSincronizacaoEvent.Tipo.CANCELADO
                : AgendamentoSincronizacaoEvent.Tipo.ATUALIZADO);
        return salvo;
    }

    public void deletar(String id) {
        Agendamento existente = agendamentoRepository
                .findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agendamento não encontrado."));
        agendamentoRepository.delete(existente);
        if (existente.getStatus() != StatusAgendamentoEnum.CANCELADO) {
            devolverSeSemConsulta(existente.getProcedimentoId(), existente.getClinicaId());
        }
        publicarSincronizacao(existente, AgendamentoSincronizacaoEvent.Tipo.EXCLUIDO);
    }
}
