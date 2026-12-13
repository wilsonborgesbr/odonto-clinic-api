package com.example.demo.repository;

import com.example.demo.model.AsaasCobrancaPaciente;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface AsaasCobrancaPacienteRepository extends MongoRepository<AsaasCobrancaPaciente, String> {

    Optional<AsaasCobrancaPaciente> findByClinicaIdAndAsaasPaymentId(String clinicaId, String asaasPaymentId);

    java.util.List<AsaasCobrancaPaciente> findByClinicaIdAndContaReceberIdInAndAsaasPaymentIdNotNull(
            String clinicaId, java.util.Collection<String> contaReceberIds);

    Optional<AsaasCobrancaPaciente> findByClinicaIdAndContaReceberIdAndAbertaTrue(String clinicaId, String contaReceberId);

    java.util.List<AsaasCobrancaPaciente> findByClinicaIdAndContaReceberId(String clinicaId, String contaReceberId);

    Optional<AsaasCobrancaPaciente> findFirstByClinicaIdAndContaReceberIdAndAsaasPaymentIdNotNullOrderByCreatedAtDesc(
            String clinicaId, String contaReceberId);
}
