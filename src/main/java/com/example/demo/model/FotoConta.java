package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/** Foto da conta única (docs/contrato-conta-unica.md): a mesma em todas as clínicas. O id é o da conta. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "conta_fotos")
public class FotoConta {
    @Id
    private String contaId;
    private String tipo;
    private byte[] dados;
    private LocalDateTime atualizadoEm;
}
