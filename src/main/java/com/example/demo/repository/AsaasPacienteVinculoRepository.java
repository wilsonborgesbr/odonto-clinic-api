package com.example.demo.repository;

import com.example.demo.model.AsaasPacienteVinculo;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface AsaasPacienteVinculoRepository extends MongoRepository<AsaasPacienteVinculo, String> {

    Optional<AsaasPacienteVinculo> findByClinicaIdAndPacienteId(String clinicaId, String pacienteId);
}
