package com.example.demo.dto;

import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.RoleEnum;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.Set;

@Data
public class AtualizarUsuarioDTO {

    @NotBlank(message = "Nome é obrigatório")
    private String name;

    @NotBlank(message = "E-mail é obrigatório")
    @Email(message = "E-mail inválido")
    private String email;

    @NotNull(message = "Cargo é obrigatório")
    private RoleEnum role;

    /** Se null, usa permissões padrão do role. */
    private Set<PermissaoEnum> permissoes;

    /** Escopo da agenda Google deste usuário; só o proprietário/sócio pode alterar. Se null, mantém o atual. */
    private com.example.demo.enums.EscopoGoogleCalendarEnum escopoGoogleCalendar;

    /** Vínculo com o cadastro: null mantém o atual, vazio remove. */
    private String funcionarioId;
    private String dentistaId;

    /** Não é mais aceito: preenchido, a edição é recusada (credenciais só pelo titular, docs/contrato-conta-unica.md). */
    private String novaSenha;
}
