package com.example.demo.service;

import com.example.demo.dto.VersaoFinanceiroResponse;
import com.example.demo.model.VersaoFinanceiro;
import com.example.demo.security.AuthContextHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * Versão do financeiro de cada clínica: sobe a cada conta a receber ou a pagar criada, editada, baixada (à mão ou pelo
 * Asaas), estornada ou excluída. A tela consulta só o número e recarrega as listas quando ele muda.
 */
@Service
public class VersaoFinanceiroService {

    private static final Logger log = LoggerFactory.getLogger(VersaoFinanceiroService.class);

    private final MongoTemplate mongoTemplate;

    public VersaoFinanceiroService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** Nunca derruba a operação que mudou o financeiro: no pior caso, a tela só percebe na próxima mudança. */
    public void mudou(String clinicaId) {
        if (clinicaId == null) {
            return;
        }
        try {
            mongoTemplate.upsert(Query.query(Criteria.where("_id").is(clinicaId)),
                    new Update().inc("versao", 1L).set("atualizadoEm", LocalDateTime.now()),
                    VersaoFinanceiro.class);
        } catch (RuntimeException e) {
            log.warn("Não foi possível subir a versão do financeiro da clínica {}: {}", clinicaId, e.getClass().getSimpleName());
        }
    }

    public VersaoFinanceiroResponse atual() {
        VersaoFinanceiro v = mongoTemplate.findById(AuthContextHelper.currentClinicaId(), VersaoFinanceiro.class);
        return v == null || v.getVersao() == null
                ? new VersaoFinanceiroResponse(0L, null)
                : new VersaoFinanceiroResponse(v.getVersao(), v.getAtualizadoEm());
    }
}
