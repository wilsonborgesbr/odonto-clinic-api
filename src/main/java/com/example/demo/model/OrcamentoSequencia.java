package com.example.demo.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Último número de orçamento usado pela clínica ({@code _id} é o id da clínica). */
@Data
@Document(collection = "orcamento_sequencias")
public class OrcamentoSequencia {

    @Id
    private String clinicaId;
    private int ultimo;
}
