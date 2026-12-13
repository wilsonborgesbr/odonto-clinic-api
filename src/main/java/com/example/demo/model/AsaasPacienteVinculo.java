package com.example.demo.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/**
 * Paciente da clínica -> cliente (customer) na conta Asaas da clínica. Fora do Paciente para não sujar o prontuário.
 * Vale só para a conexão em que foi criado (conexaoDesde) e para o mesmo pagador: mudou um dos dois, resolve de novo.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "asaas_pacientes_vinculos")
@CompoundIndex(name = "clinica_paciente_unique", def = "{'clinicaId': 1, 'pacienteId': 1}", unique = true)
@CompoundIndex(name = "clinica_customer", def = "{'clinicaId': 1, 'asaasCustomerId': 1}")
public class AsaasPacienteVinculo {

    @Id
    private String id;

    private String clinicaId;
    private String pacienteId;
    private String asaasCustomerId;
    /** Só os dígitos do CPF/CNPJ de quem paga (o paciente ou o responsável). */
    @ToString.Exclude
    private String pagadorCpfCnpj;
    /** Criado pelo Bokka (atualizável) ou já existia na conta da clínica (nunca sobrescrito). */
    private Boolean criadoPeloBokka;
    private LocalDateTime conexaoDesde;
    private LocalDateTime ultimaAtualizacaoCadastroEm;
    /**
     * Quando o endereço do paciente foi enviado ao cliente do Asaas (só cliente criado pelo Bokka). Nulo: o cliente ainda não
     * tem o endereço (criado antes da NFS-e ou pelo caminho sem endereço) e é sincronizado antes de emitir a nota.
     */
    private LocalDateTime enderecoSincronizadoEm;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
