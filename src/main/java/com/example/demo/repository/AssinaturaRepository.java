package com.example.demo.repository;

import com.example.demo.model.Assinatura;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AssinaturaRepository extends MongoRepository<Assinatura, String> {

    Optional<Assinatura> findByClinicaId(String clinicaId);

    boolean existsByClinicaId(String clinicaId);

    Optional<Assinatura> findFirstByAsaasSubscriptionId(String asaasSubscriptionId);

    Optional<Assinatura> findFirstByAssinaturaPendenteTrocaAsaasSubscriptionId(String asaasSubscriptionId);

    Optional<Assinatura> findFirstByAsaasCustomerId(String asaasCustomerId);
}
