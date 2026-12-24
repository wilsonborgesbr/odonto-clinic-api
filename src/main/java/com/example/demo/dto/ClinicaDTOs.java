package com.example.demo.dto;

import com.example.demo.model.Endereco;
import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.enums.TipoPessoaEnum;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;

/** Dados da clínica e alteração de senha do logado (docs/contrato-perfil-clinica.md). */
public final class ClinicaDTOs {

    private ClinicaDTOs() {}

    public record DadosClinica(TipoPessoaEnum tipoPessoa, DenominacaoEnum denominacao, String nome, String razaoSocial, String cnpj, String cpf,
                               String telefone, String emailContato, Endereco endereco) {}

    /** {@code tipoPessoa} e {@code denominacao} chegam como texto, para o erro dizer o campo. */
    public record AlterarDados(String tipoPessoa, String denominacao, String nome, String razaoSocial, String cnpj, String cpf, String telefone,
                               @Email(message = "E-mail de contato inválido.") String emailContato, @Valid Endereco endereco) {}

    public record AlterarSenha(String senhaAtual, String novaSenha, String confirmacao) {}

    /** {@code token}: o novo JWT da sessão atual (as outras sessões são encerradas). */
    public record SenhaAlterada(String mensagem, String token) {}
}
