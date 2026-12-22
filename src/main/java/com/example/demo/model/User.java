package com.example.demo.model;

import com.example.demo.enums.EscopoGoogleCalendarEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusContaEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Conta de acesso ao sistema. Cada {@code User} pertence a UMA {@code Clinica}
 * — o par (email, clinicaId) é único, mas o mesmo email pode existir em
 * clínicas diferentes (útil para franquias).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "users")
@CompoundIndexes({
    @CompoundIndex(name = "email_clinica_unique", def = "{'email': 1, 'clinicaId': 1}", unique = true)
})
public class User implements UserDetails {

    @Id
    private String id;

    private String name;

    /** Único dentro da clínica, não global. Serve como username. */
    private String email;

    private String password;

    /**
     * FK para {@code Clinica}. Todo dado do sistema é isolado por este id.
     */
    @Indexed
    private String clinicaId;

    /**
     * Conta única da pessoa (coleção contas). Com o campo, e-mail, senha e versão de sessão valem os da Conta; sem ele
     * (antes da migração ou vínculo ainda não confirmado), os deste documento (docs/contrato-conta-unica.md).
     */
    private String contaId;

    /** Papel do usuário. Define permissões padrão. */
    private RoleEnum role;

    /**
     * Permissões explícitas — quando nulo/vazio, usa-se as permissões padrão do role.
     * Quando preenchido, sobrescreve as padrões (proprietário customizou), menos em PROPRIETARIO e SOCIO.
     */
    private Set<PermissaoEnum> permissoes;

    /** Vínculo opcional com registro de Funcionario/Dentista da clínica. */
    private String funcionarioId;
    private String dentistaId;

    /**
     * O que cai na agenda Google deste usuário (a conta Google é sempre a própria). Definido pelo proprietário/sócio;
     * ausente = SOMENTE_PROPRIO.
     */
    private EscopoGoogleCalendarEnum escopoGoogleCalendar;

    /** Soft delete de login (usuário não removido mas bloqueado). */
    @Builder.Default
    private Boolean ativo = true;

    /** Sobe a cada troca de senha, sempre por $inc ({@link #incrementarVersaoSessao}); token com versão diferente é recusado. Ausente vale 0. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Integer versaoSessao;

    /** Quando a foto de perfil foi enviada (null sem foto); muda só pelas rotas /api/usuarios/me/foto. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private LocalDateTime fotoAtualizadaEm;

    /** Encerra as sessões abertas do usuário (atômico). */
    public static void incrementarVersaoSessao(org.springframework.data.mongodb.core.MongoTemplate mongo, String userId) {
        mongo.updateFirst(org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("id").is(userId)),
                new org.springframework.data.mongodb.core.query.Update().inc("versaoSessao", 1), User.class);
    }

    /**
     * Ausente (null) em contas legadas e criadas pelo painel = tratado como confirmado.
     * Só o auto-cadastro de clínica grava {@code false} até o dono clicar no link do e-mail.
     */
    private Boolean emailConfirmado;

    private LocalDateTime emailConfirmadoEm;

    /** Ausente (null) = ATIVO. */
    private StatusContaEnum statusConta;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** Preferências pessoais do usuário (ex.: ocultar informações financeiras). */
    private UserPreferences preferences;

    // ============ Spring Security UserDetails ============

    /**
     * Autoridades: uma para o role e uma para cada permissão efetiva.
     * Usadas por {@code @PreAuthorize("hasAuthority('PACIENTES')")} nos endpoints.
     */
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        List<GrantedAuthority> auths = new ArrayList<>();
        if (role != null) {
            auths.add(new SimpleGrantedAuthority("ROLE_" + role.name()));
        }
        for (PermissaoEnum p : permissoesEfetivas()) {
            auths.add(new SimpleGrantedAuthority(p.name()));
        }
        return auths;
    }

    /** Escopo da agenda Google deste usuário; sem definição vale SOMENTE_PROPRIO. */
    public EscopoGoogleCalendarEnum escopoGoogleEfetivo() {
        return escopoGoogleCalendar != null ? escopoGoogleCalendar : EscopoGoogleCalendarEnum.SOMENTE_PROPRIO;
    }

    /**
     * Permissões efetivas = todas para PROPRIETARIO e SOCIO; nos demais, customizadas se existirem, senão padrões do role.
     * Método também usado no login pra popular claims do JWT.
     */
    public Set<PermissaoEnum> permissoesEfetivas() {
        if (temAcessoTotal()) {
            return EnumSet.allOf(PermissaoEnum.class);
        }
        if (permissoes != null && !permissoes.isEmpty()) {
            return EnumSet.copyOf(permissoes);
        }
        if (role != null) {
            return role.permissoesPadrao();
        }
        return EnumSet.noneOf(PermissaoEnum.class);
    }

    /** Proprietário ou sócio. */
    public boolean temAcessoTotal() {
        return role != null && role.temAcessoTotal();
    }

    /** Legado sem o campo conta como confirmado. */
    public int versaoSessaoEfetiva() {
        return versaoSessao == null ? 0 : versaoSessao;
    }

    public boolean emailEstaConfirmado() {
        return !Boolean.FALSE.equals(emailConfirmado);
    }

    public boolean contaBloqueada() {
        return statusConta == StatusContaEnum.BLOQUEADO;
    }

    /** Convidado que ainda não definiu a própria senha ({@code password} nulo). */
    public boolean pendenteAtivacao() {
        return statusConta == StatusContaEnum.PENDENTE_ATIVACAO;
    }

    /** Só a conta; o cadastro vinculado e quem chama isto estão em {@code AcessoUsuarioService}. */
    public boolean podeEntrar() {
        return Boolean.TRUE.equals(ativo) && !contaBloqueada() && !pendenteAtivacao();
    }

    @Override public String getPassword() { return password; }
    @Override public String getUsername() { return email; }
    @Override public boolean isAccountNonExpired() { return true; }
    @Override public boolean isAccountNonLocked() { return Boolean.TRUE.equals(ativo); }
    @Override public boolean isCredentialsNonExpired() { return true; }
    @Override public boolean isEnabled() { return Boolean.TRUE.equals(ativo); }
}
