package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/** Foto de perfil do usuário (docs/contrato-foto-perfil.md). O id é o do usuário: uma por usuário. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "usuario_fotos")
public class FotoUsuario {
    @Id
    private String userId;
    private String clinicaId;
    private String tipo;
    private byte[] dados;
    private LocalDateTime atualizadoEm;
}
