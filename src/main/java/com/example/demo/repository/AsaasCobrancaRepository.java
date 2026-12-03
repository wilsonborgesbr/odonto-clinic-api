package com.example.demo.repository;

import com.example.demo.model.AsaasCobranca;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AsaasCobrancaRepository extends MongoRepository<AsaasCobranca, String> {

    Optional<AsaasCobranca> findByAsaasPaymentId(String asaasPaymentId);

    Optional<AsaasCobranca> findByClinicaIdAndAsaasPaymentId(String clinicaId, String asaasPaymentId);

    Page<AsaasCobranca> findByClinicaIdOrderByDueDateDesc(String clinicaId, Pageable pageable);
}
