package com.example.demo.model;

import com.example.demo.enums.EspecialidadeEnum;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.Valid;
import com.example.demo.enums.SexoEnum;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "dentistas")
@CompoundIndexes({
        @CompoundIndex(
                name = "clinica_cro_unique",
                def = "{'clinicaId': 1, 'cro': 1}",
                unique = true,
                partialFilter = "{'cro': {$type: 'string', $gt: ''}}"
        ),
        @CompoundIndex(
                name = "clinica_cpf_unique",
                def = "{'clinicaId': 1, 'cpf': 1}",
                unique = true,
                partialFilter = "{'cpf': {$type: 'string', $gt: ''}}"
        )
})
public class Dentista {

    @Id
    private String id;

    @Indexed
    private String clinicaId;

    @NotBlank(message = "Nome completo é obrigatório")
    private String nomeCompleto;

    @NotBlank(message = "CRO é obrigatório")
    private String cro;

    private String cpf;

    private List<EspecialidadeEnum> especialidades;

    @Email(message = "E-mail inválido")
    private String email;

    private String telefoneCelular;

    @NotNull(message = "Sexo é obrigatório")
    private SexoEnum sexo;

    @Valid
    private Endereco endereco;

    private String fotoUrl;

    /** Quando a foto foi enviada (null sem foto); muda só pelas rotas /foto. Serve de versão para o cache da imagem. */
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private java.time.LocalDateTime fotoAtualizadaEm;
    /**
     * Comissão padrão do dentista parceiro, de 0 a 100. Fora de /api/dentistas: quem cuida do cadastro não vê nem muda
     * comissão. Lê-se e muda-se pelas rotas de comissão do relatório.
     */
    @JsonIgnore
    private Double percentualComissaoPadrao;

    /** Modelo de repasse; nulo nos cadastros antigos (vale PERCENTUAL com percentual padrão, senão NENHUM). */
    @JsonIgnore
    private com.example.demo.enums.ModeloRemuneracaoEnum modeloRemuneracao;

    /** Valor da diária de atendimento inteira, em centavos. */
    @JsonIgnore
    private Long valorDiaria;

    /** Valor fixo padrão por procedimento, em centavos (modelos VALOR_FIXO e MISTO). */
    @JsonIgnore
    private Long valorFixoPadraoCentavos;

    /** Regras de comissão por especialidade ou procedimento; fora do cadastro, mudam só pela rota de comissões. */
    @JsonIgnore
    private List<RegraComissao> regrasComissao;

    private Boolean ativo;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
