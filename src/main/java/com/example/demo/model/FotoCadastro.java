package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/** Foto de dentista ou funcionário (docs/contrato-fotos-cadastros.md). Id "DENTISTA:<id>" ou "FUNCIONARIO:<id>". */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "cadastro_fotos")
public class FotoCadastro {
    @Id
    private String id;
    private String clinicaId;
    private String tipo;
    private byte[] dados;
    private LocalDateTime atualizadoEm;
}
