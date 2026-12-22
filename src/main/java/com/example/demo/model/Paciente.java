package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import com.example.demo.validation.DataNaoFutura;
import jakarta.validation.Valid;
import com.example.demo.enums.SexoEnum;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "pacientes")
@CompoundIndex(
        name = "clinica_cpf_unique",
        def = "{'clinicaId': 1, 'cpf': 1}",
        unique = true,
        partialFilter = "{'cpf': {$gt: ''}}"
)
public class Paciente {

    @Id
    private String id;

    @Indexed
    private String clinicaId;

    // Dados Pessoais
    @NotBlank(message = "Nome completo é obrigatório")
    private String nomeCompleto;

    @NotBlank(message = "CPF é obrigatório")
    private String cpf;

    private String rg;

    @DataNaoFutura(message = "Data de nascimento não pode ser futura")
    private LocalDate dataNascimento;

    private String responsavelNome;
    private String responsavelCpf;

    @NotNull(message = "Sexo é obrigatório")
    private SexoEnum sexo;

    private EstadoCivil estadoCivil;
    private String profissao;

    // Contato
    @Email(message = "E-mail inválido")
    private String email;

    private String telefoneCelular;
    private String telefoneFixo;
    private String nomeContatoEmergencia;
    private String telefoneEmergencia;

    // Endereço
    @Valid
    private Endereco endereco;

    // Dados Clínicos
    private String tipoSanguineo;

    // Dados Administrativos
    private String numeroProntuario;

    @NotNull(message = "Tipo de paciente é obrigatório")
    private TipoPaciente tipoPaciente;

    private String convenioId;

    // Convênio: tudo opcional, também para quem é particular
    @Size(max = 40, message = "O número da carteirinha deve ter no máximo 40 caracteres.")
    private String numeroCarteirinha;

    @Size(max = 80, message = "O plano do convênio deve ter no máximo 80 caracteres.")
    private String planoConvenio;

    private LocalDate validadeCarteirinha;

    @Size(max = 120, message = "O nome do titular deve ter no máximo 120 caracteres.")
    private String titularConvenio;

    private TipoPagamento tipoPagamento;
    private ComoConheceu comoConheceu;
    private String fotoUrl;

    /** Quando a foto foi enviada (null sem foto); muda só pelas rotas /foto. Serve de versão para o cache da imagem. */
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private java.time.LocalDateTime fotoAtualizadaEm;
    private Boolean ativo;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // Enums de Controle
    public enum EstadoCivil {
        SOLTEIRO, CASADO, DIVORCIADO, VIUVO, OUTRO
    }

    public enum TipoPagamento {
        PIX, DINHEIRO, CARTAO_CREDITO, CARTAO_DEBITO
    }

    public enum TipoPaciente {
        CONVENIO, PARTICULAR, MISTO
    }

    public enum ComoConheceu {
        INDICACAO, INSTAGRAM, GOOGLE, OUTRO
    }
}
