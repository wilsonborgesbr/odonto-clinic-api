package com.example.demo.config;

import com.example.demo.model.AsaasCobranca;
import com.example.demo.model.AsaasWebhookEvento;
import com.example.demo.model.Assinatura;
import com.example.demo.model.Clinica;
import com.example.demo.repository.AssinaturaRepository;
import com.example.demo.repository.ClinicaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Na subida (idempotente): cria os índices das coleções de cobrança — a unicidade de {@code eventId},
 * {@code asaasPaymentId} e {@code clinicaId} é o que garante a idempotência — e grava CORTESIA para toda clínica
 * que ainda não tem assinatura (as anteriores à cobrança, como bokka-dev e consultoriotainahsantos).
 */
@Component
public class AssinaturaInicializacao {

    private static final Logger log = LoggerFactory.getLogger(AssinaturaInicializacao.class);

    @Autowired
    private MongoTemplate mongoTemplate;
    @Autowired
    private ClinicaRepository clinicaRepository;
    @Autowired
    private AssinaturaRepository assinaturaRepository;

    @EventListener(ApplicationReadyEvent.class)
    public void inicializar() {
        if (criarIndices()) {
            migrarClinicasSemAssinatura();
        }
    }

    boolean criarIndices() {
        var resolver = new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext());
        for (Class<?> tipo : new Class<?>[]{Assinatura.class, AsaasCobranca.class, AsaasWebhookEvento.class}) {
            try {
                IndexOperations ops = mongoTemplate.indexOps(tipo);
                for (IndexDefinition indice : resolver.resolveIndexFor(tipo)) {
                    ops.createIndex(indice);
                }
            } catch (RuntimeException e) {
                log.error("Não foi possível criar os índices de {}: {}", tipo.getSimpleName(), e.getMessage());
                return false;
            }
        }
        return true;
    }

    /** Insere só onde falta: uma clínica que já tem assinatura (teste grátis, paga ou cortesia) nunca é alterada. */
    void migrarClinicasSemAssinatura() {
        int migradas = 0;
        for (Clinica clinica : clinicaRepository.findAll()) {
            if (assinaturaRepository.existsByClinicaId(clinica.getId())) {
                continue;
            }
            try {
                Assinatura cortesia = Assinatura.cortesia(clinica.getId());
                cortesia.setCreatedAt(LocalDateTime.now());
                cortesia.setUpdatedAt(LocalDateTime.now());
                assinaturaRepository.insert(cortesia);
                migradas++;
                log.info("Clínica {} sem assinatura marcada como CORTESIA.", clinica.getCodigo());
            } catch (DuplicateKeyException e) {
                // cadastrada ao mesmo tempo: o teste grátis gravado no cadastro prevalece
            }
        }
        if (migradas > 0) {
            log.info("{} clínica(s) anterior(es) à cobrança marcadas como CORTESIA.", migradas);
        }
    }
}
