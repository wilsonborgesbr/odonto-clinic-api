package com.example.demo.dto;

import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusContaEnum;
import com.example.demo.model.User;
import com.example.demo.model.UserPreferences;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Set;

/** Representação de {@code User} para o frontend — sem exposer da senha. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UsuarioDTO {
    private String id;
    private String name;
    private String email;
    private RoleEnum role;
    private Set<PermissaoEnum> permissoes;
    private com.example.demo.enums.EscopoGoogleCalendarEnum escopoGoogleCalendar;
    private Boolean ativo;
    private StatusContaEnum statusConta;
    private String funcionarioId;
    private String dentistaId;
    private boolean emailConfirmado;
    private LocalDateTime createdAt;
    private UserPreferences preferences;
    private LocalDateTime fotoAtualizadaEm;

    /** {@code temAcesso}: a regra do login (AcessoUsuarioService); sem acesso, a clínica não recebe a versão da foto. */
    public static UsuarioDTO from(User user, boolean temAcesso) {
        UsuarioDTO dto = new UsuarioDTO();
        dto.setId(user.getId());
        dto.setName(user.getName());
        dto.setEmail(user.getEmail());
        dto.setRole(user.getRole());
        dto.setPermissoes(user.permissoesEfetivas());
        dto.setEscopoGoogleCalendar(user.escopoGoogleEfetivo());
        dto.setAtivo(user.getAtivo());
        dto.setStatusConta(user.getStatusConta() != null ? user.getStatusConta() : StatusContaEnum.ATIVO);
        dto.setFuncionarioId(user.getFuncionarioId());
        dto.setDentistaId(user.getDentistaId());
        dto.setEmailConfirmado(user.emailEstaConfirmado());
        dto.setCreatedAt(user.getCreatedAt());
        dto.setFotoAtualizadaEm(temAcesso ? user.getFotoAtualizadaEm() : null);
        dto.setPreferences(user.getPreferences() != null
                ? user.getPreferences()
                : UserPreferences.builder().build());
        return dto;
    }
}
