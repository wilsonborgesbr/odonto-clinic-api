package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/** Logotipo da clínica para os PDFs (docs/contrato-logo-clinica.md). O id é o da clínica: um por clínica. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "clinica_logos")
public class LogoClinica {
    @Id
    private String clinicaId;
    private String tipo;
    private byte[] dados;
    private LocalDateTime atualizadoEm;
}
