package com.example.demo.model;

import com.example.demo.enums.OrigemDiariaEnum;
import com.example.demo.enums.TipoDiariaEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Diária de atendimento de um dentista parceiro: uma por dentista por dia. Valor em centavos. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "diarias_dentista")
public class DiariaDentista {

    @Id
    private String id;
    private String clinicaId;
    private String dentistaId;
    private LocalDate data;
    private TipoDiariaEnum tipo;
    private Long valor;
    private OrigemDiariaEnum origem;
    private String observacao;
    private String criadoPorUserId;
    private String criadoPorNome;
    private LocalDateTime criadoEm;
    private LocalDateTime atualizadoEm;
}
