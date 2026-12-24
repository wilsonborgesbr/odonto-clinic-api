package com.example.demo.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.LocalDateTime;

/**
 * Identidade global da pessoa (docs/contrato-conta-unica.md): um e-mail e uma senha para todas as clínicas.
 * O vínculo com cada clínica continua sendo o {@link User} (mesmo userId no JWT), que aponta para cá por {@code contaId}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "contas")
public class Conta {

    @Id
    private String id;

    /** Normalizado (minúsculo, sem espaços); único entre todas as contas (índice contas_email_unique). */
    private String email;

    @JsonIgnore
    private String password;

    /** Sobe a cada troca de senha, sempre por $inc; derruba as sessões de todas as clínicas. Ausente vale 0. */
    @JsonIgnore
    private Integer versaoSessao;

    /** Ausente (null) vale confirmado, como no {@link User}. */
    private Boolean emailConfirmado;

    private LocalDateTime emailConfirmadoEm;

    /**
     * Migração com dúvida de posse (e-mail repetido com senhas diferentes): o login por senha fica recusado até a pessoa
     * redefinir a senha pelo e-mail. Ausente vale false.
     */
    private Boolean senhaBloqueada;

    /**
     * Desde quando a conta não tem nenhum vínculo ativo (null enquanto tiver). Base da rotina de contas inativas:
     * 12 meses sem vínculo, aviso por e-mail e exclusão 30 dias depois sem resposta.
     */
    private LocalDateTime semVinculoAtivoDesde;

    /** Foto da conta (null sem foto); vale para todos os vínculos. */
    private LocalDateTime fotoAtualizadaEm;

    /**
     * Valor de {@code avisoInatividadeEnviadoEm} que marca a exclusão pedida pelo titular: já vencido, para a rotina
     * concluí-la, e impossível como data de um aviso real.
     */
    public static final LocalDateTime EXCLUSAO_PEDIDA_PELO_TITULAR = LocalDateTime.of(1970, 1, 1, 0, 0);

    /**
     * Quando saiu o aviso de exclusão por inatividade (12 meses sem vínculo ativo); a exclusão vem 30 dias depois.
     * Também pode trazer {@link #EXCLUSAO_PEDIDA_PELO_TITULAR}.
     */
    private LocalDateTime avisoInatividadeEnviadoEm;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public int versaoSessaoEfetiva() {
        return versaoSessao == null ? 0 : versaoSessao;
    }

    public boolean emailEstaConfirmado() {
        return !Boolean.FALSE.equals(emailConfirmado);
    }

    /** Só entra por senha com hash gravado e sem bloqueio da migração. */
    public boolean aceitaLoginPorSenha() {
        return password != null && !Boolean.TRUE.equals(senhaBloqueada);
    }

    /**
     * Copia o hash da senha da conta para todos os vínculos. Mantém o plano de volta simples: com o JAR anterior, cada
     * vínculo entra com a senha atual da conta (docs/contrato-conta-unica.md, seção 8).
     */
    public static void espelharSenha(MongoTemplate mongo, String contaId, String hash) {
        mongo.updateMulti(Query.query(Criteria.where("contaId").is(contaId)), new Update().set("password", hash), User.class);
    }

    /** Encerra as sessões da conta em todas as clínicas (atômico). */
    public static void incrementarVersaoSessao(MongoTemplate mongo, String contaId) {
        mongo.updateFirst(Query.query(Criteria.where("id").is(contaId)), new Update().inc("versaoSessao", 1), Conta.class);
    }
}
