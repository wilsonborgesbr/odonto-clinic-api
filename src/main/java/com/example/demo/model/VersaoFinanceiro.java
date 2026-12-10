package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/** Contador por clínica que sobe a cada mudança em contas a receber ou a pagar. O id é o clinicaId. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "versoes_financeiro")
public class VersaoFinanceiro {

    @Id
    private String clinicaId;
    private Long versao;
    private LocalDateTime atualizadoEm;
}
