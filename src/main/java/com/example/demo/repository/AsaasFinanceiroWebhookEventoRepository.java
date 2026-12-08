package com.example.demo.repository;

import com.example.demo.model.AsaasFinanceiroWebhookEvento;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface AsaasFinanceiroWebhookEventoRepository extends MongoRepository<AsaasFinanceiroWebhookEvento, String> {

    Optional<AsaasFinanceiroWebhookEvento> findByClinicaIdAndEventId(String clinicaId, String eventId);
}
