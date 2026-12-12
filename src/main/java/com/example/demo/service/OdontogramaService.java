package com.example.demo.service;

import com.example.demo.model.Odontograma;
import com.example.demo.repository.OdontogramaRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FusoBrasil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class OdontogramaService {

    @Autowired
    private OdontogramaRepository odontogramaRepository;

    @Autowired
    private PacienteRepository pacienteRepository;

    @Autowired
    private VinculoClinicaValidator vinculos;

    private Clock relogio = Clock.systemUTC();

    public Odontograma criar(Odontograma odontograma) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        if (odontograma.getPacienteId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID do paciente não pode ser nulo.");
        }

        var pacienteOpt = pacienteRepository.findByIdAndClinicaId(odontograma.getPacienteId(), clinicaId);
        if (pacienteOpt.isEmpty() || !Boolean.TRUE.equals(pacienteOpt.get().getAtivo())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente não encontrado.");
        }

        vinculos.dentista(odontograma.getDentistaId(), null, clinicaId);

        odontograma.setId(null);
        odontograma.setClinicaId(clinicaId);
        odontograma.setDataAvaliacao(FusoBrasil.hoje(relogio));
        odontograma.setCreatedAt(LocalDateTime.now());

        return odontogramaRepository.save(odontograma);
    }

    public List<Odontograma> listarPorPacienteId(String pacienteId) {
        return odontogramaRepository.findByClinicaIdAndPacienteIdOrderByCreatedAtDesc(
                AuthContextHelper.currentClinicaId(), pacienteId);
    }

    public Odontograma buscarMaisRecentePorPacienteId(String pacienteId) {
        return odontogramaRepository
                .findTopByClinicaIdAndPacienteIdOrderByCreatedAtDesc(AuthContextHelper.currentClinicaId(), pacienteId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Nenhum odontograma encontrado para o paciente informado."));
    }

    public Odontograma buscarPorId(String id) {
        return odontogramaRepository
                .findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Odontograma não encontrado."));
    }
}
