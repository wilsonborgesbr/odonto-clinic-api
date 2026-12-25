package com.example.demo.repository;

import com.example.demo.model.Orcamento;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface OrcamentoRepository extends MongoRepository<Orcamento, String> {

    Optional<Orcamento> findByIdAndClinicaId(String id, String clinicaId);

    Optional<Orcamento> findByClinicaIdAndNumeroAndVersao(String clinicaId, Integer numero, Integer versao);

    List<Orcamento> findByClinicaIdAndPacienteIdOrderByCreatedAtDesc(String clinicaId, String pacienteId);
}
