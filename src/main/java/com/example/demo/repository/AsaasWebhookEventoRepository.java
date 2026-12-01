package com.example.demo.repository;

import com.example.demo.model.AsaasWebhookEvento;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AsaasWebhookEventoRepository extends MongoRepository<AsaasWebhookEvento, String> {

    Optional<AsaasWebhookEvento> findByEventId(String eventId);
}
