package com.example.demo.service;

import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoAgendamentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.googlecalendar.AgendamentoSincronizacaoEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import com.example.demo.model.Agendamento;
import com.example.demo.model.Procedimento;
import com.example.demo.repository.AgendamentoRepository;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.security.AuthContextHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;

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

        Agendamento salvo = agendamentoRepository.save(agendamento);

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

        existente.setPacienteId(dadosAtualizados.getPacienteId());
        existente.setDentistaId(dadosAtualizados.getDentistaId());
        existente.setProcedimentoId(dadosAtualizados.getProcedimentoId());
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

        Agendamento salvo = agendamentoRepository.save(existente);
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
        publicarSincronizacao(existente, AgendamentoSincronizacaoEvent.Tipo.EXCLUIDO);
    }
}
