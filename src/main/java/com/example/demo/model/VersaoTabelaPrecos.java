package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Versão anterior de uma tabela de preços (convênio ou, com {@code convenioId} nulo, a particular), só leitura. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "tabela_precos_versoes")
@CompoundIndex(name = "tabela_arquivada", def = "{'clinicaId': 1, 'convenioId': 1, 'arquivadaEm': -1}")
public class VersaoTabelaPrecos {
    @Id
    private String id;
    private String clinicaId;
    private String convenioId;
    private LocalDate vigenteDesde;
    private LocalDate vigenteAte;
    private List<ItemTabelaConvenio> itens;
    private String alteradaPor;
    private LocalDateTime alteradaEm;
    private LocalDateTime arquivadaEm;
}
