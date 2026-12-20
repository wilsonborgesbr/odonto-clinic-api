package com.example.demo.service;

import com.example.demo.repository.ConvenioRepository;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.repository.ProcedimentoRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.model.Dentista;

import java.util.Optional;

/**
 * Garante que um id de vínculo recebido do cliente aponta para registro da clínica de quem está logado. Vazio é
 * aceito (vínculo opcional), e um valor igual ao que já estava gravado não é reconferido: editar um registro antigo
 * não pode falhar porque o dentista foi inativado ou o procedimento foi excluído. Registro de outra clínica e
 * registro inexistente respondem igual.
 */
@Component
public class VinculoClinicaValidator {

    private final PacienteRepository pacienteRepository;
    private final DentistaRepository dentistaRepository;
    private final ProcedimentoRepository procedimentoRepository;
    private final ConvenioRepository convenioRepository;

    public VinculoClinicaValidator(PacienteRepository pacienteRepository, DentistaRepository dentistaRepository,
                                   ProcedimentoRepository procedimentoRepository, ConvenioRepository convenioRepository) {
        this.pacienteRepository = pacienteRepository;
        this.dentistaRepository = dentistaRepository;
        this.procedimentoRepository = procedimentoRepository;
        this.convenioRepository = convenioRepository;
    }

    public void paciente(String novo, String atual, String clinicaId) {
        if (precisaConferir(novo, atual)) {
            exigir(pacienteRepository.findByIdAndClinicaId(novo, clinicaId), "Paciente não encontrado.");
        }
    }

    public void dentista(String novo, String atual, String clinicaId) {
        if (precisaConferir(novo, atual)) {
            exigir(dentistaRepository.findByIdAndClinicaId(novo, clinicaId), "Dentista não encontrado.");
        }
    }

    /** O dentista a vincular (com o percentual de comissão padrão, para o retrato). */
    public Dentista dentistaDaClinica(String id, String clinicaId) {
        return dentistaRepository.findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dentista não encontrado."));
    }

    public void procedimento(String novo, String atual, String clinicaId) {
        if (precisaConferir(novo, atual)) {
            exigir(procedimentoRepository.findByIdAndClinicaId(novo, clinicaId), "Procedimento não encontrado.");
        }
    }

    public void convenio(String novo, String atual, String clinicaId) {
        if (precisaConferir(novo, atual)) {
            exigir(convenioRepository.findByIdAndClinicaId(novo, clinicaId), "Convênio não encontrado.");
        }
    }

    public static final String MSG_CONVENIO_INATIVO = "Convênio inativo. Selecione um convênio ativo ou reative o cadastro do convênio.";

    /** Vínculo novo com convênio: da clínica e ativo. O que o registro já tinha continua valendo, mesmo inativo. */
    public void convenioAtivo(String novo, String atual, String clinicaId) {
        if (precisaConferir(novo, atual)) {
            var c = convenioRepository.findByIdAndClinicaId(novo, clinicaId);
            exigir(c, "Convênio não encontrado.");
            if (!Boolean.TRUE.equals(c.get().getAtivo())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CONVENIO_INATIVO);
            }
        }
    }

    private static boolean precisaConferir(String novo, String atual) {
        return novo != null && !novo.isBlank() && !novo.equals(atual);
    }

    private static void exigir(Optional<?> registro, String mensagem) {
        if (registro.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, mensagem);
        }
    }
}
