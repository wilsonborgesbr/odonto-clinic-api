package com.example.demo.repository;

import com.example.demo.model.AsaasCobrancaPaciente;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface AsaasCobrancaPacienteRepository extends MongoRepository<AsaasCobrancaPaciente, String> {

    Optional<AsaasCobrancaPaciente> findByClinicaIdAndAsaasPaymentId(String clinicaId, String asaasPaymentId);

    Optional<AsaasCobrancaPaciente> findByClinicaIdAndContaReceberIdAndAbertaTrue(String clinicaId, String contaReceberId);

    Optional<AsaasCobrancaPaciente> findFirstByClinicaIdAndContaReceberIdAndAsaasPaymentIdNotNullOrderByCreatedAtDesc(
            String clinicaId, String contaReceberId);
}
