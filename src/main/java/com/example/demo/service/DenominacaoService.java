package com.example.demo.service;

import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.model.Clinica;
import com.example.demo.security.AuthContextHelper;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/** Termo efetivo (clínica ou consultório) para as mensagens do backend. Lê só os campos da regra. */
@Service
public class DenominacaoService {

    private final MongoTemplate mongoTemplate;

    public DenominacaoService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** Da clínica do usuário logado. */
    public DenominacaoEnum atual() {
        return daClinica(AuthContextHelper.currentClinicaId());
    }

    /** Clínica inexistente ou id nulo: CLINICA, o termo de antes. */
    public DenominacaoEnum daClinica(String clinicaId) {
        if (clinicaId == null) {
            return DenominacaoEnum.CLINICA;
        }
        Query q = Query.query(Criteria.where("id").is(clinicaId));
        q.fields().include("tipoPessoa", "cnpj", "denominacao");
        Clinica c = mongoTemplate.findOne(q, Clinica.class);
        return c == null ? DenominacaoEnum.CLINICA : c.denominacaoEfetiva();
    }
}
