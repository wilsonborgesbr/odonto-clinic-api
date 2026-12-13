package com.example.demo.repository;

import com.example.demo.model.AsaasConfiguracaoFiscal;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface AsaasConfiguracaoFiscalRepository extends MongoRepository<AsaasConfiguracaoFiscal, String> {

    Optional<AsaasConfiguracaoFiscal> findByClinicaId(String clinicaId);
}
