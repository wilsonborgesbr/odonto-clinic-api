package com.example.demo.repository;

import com.example.demo.model.AsaasFinanceiroConexao;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface AsaasFinanceiroConexaoRepository extends MongoRepository<AsaasFinanceiroConexao, String> {

    Optional<AsaasFinanceiroConexao> findByClinicaId(String clinicaId);
}
