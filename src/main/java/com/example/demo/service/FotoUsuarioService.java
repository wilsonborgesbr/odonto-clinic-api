package com.example.demo.service;

import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.FotoUsuario;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.TipoImagem;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.LocalDateTime;

/** Foto de perfil: PNG, JPEG ou WebP pela assinatura, até 500 KB; cada usuário altera só a própria; leitura isolada por clínica. */
@Service
public class FotoUsuarioService {

    public static final int MAX_BYTES = 500 * 1024;
    public static final String MSG_TAMANHO = "A foto deve ter no máximo 500 KB.";
    static final String MSG_SEM_ARQUIVO = "Selecione o arquivo da foto.";
    static final String MSG_FORMATO = "Formato não aceito. Envie uma imagem PNG, JPEG ou WebP.";
    static final String MSG_NAO_CADASTRADA = "Foto não cadastrada.";

    public record Resumo(String tipo, long tamanhoBytes, LocalDateTime atualizadoEm) {}

    public record ImagemValidada(String tipo, byte[] dados) {}

    private final MongoTemplate mongoTemplate;

    public FotoUsuarioService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** Foto de um usuário da clínica do logado (o próprio ou outro); outra clínica ou sem foto: 404. */
    public FotoUsuario buscar(String userId) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        com.example.demo.model.User alvo = userId == null ? null : mongoTemplate.findOne(Query.query(Criteria.where("_id").is(userId)
                .and("clinicaId").is(clinicaId)), com.example.demo.model.User.class);
        if (alvo != null && alvo.getContaId() != null) {
            // Conta única: a foto é da conta, a mesma em todas as clínicas
            com.example.demo.model.FotoConta daConta = mongoTemplate.findById(alvo.getContaId(), com.example.demo.model.FotoConta.class);
            if (daConta == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NAO_CADASTRADA);
            }
            return FotoUsuario.builder().userId(userId).clinicaId(clinicaId).tipo(daConta.getTipo()).dados(daConta.getDados())
                    .atualizadoEm(daConta.getAtualizadoEm()).build();
        }
        FotoUsuario foto = userId == null ? null : mongoTemplate.findOne(Query.query(Criteria.where("_id").is(userId)
                .and("clinicaId").is(clinicaId)), FotoUsuario.class);
        if (foto == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NAO_CADASTRADA);
        }
        return foto;
    }

    public FotoUsuario buscarDoLogado() {
        return buscar(AuthContextHelper.currentUser().getId());
    }

    /** PNG, JPEG ou WebP pela assinatura, até 500 KB; erros 400 no campo "arquivo". Usado também pelas fotos dos cadastros. */
    public static ImagemValidada validar(MultipartFile arquivo) {
        if (arquivo != null && arquivo.getSize() > MAX_BYTES) {
            throw new CampoInvalidoException("arquivo", MSG_TAMANHO);
        }
        byte[] dados;
        try {
            dados = arquivo == null ? new byte[0] : arquivo.getBytes();
        } catch (IOException e) {
            throw new CampoInvalidoException("arquivo", MSG_SEM_ARQUIVO);
        }
        if (dados.length == 0) {
            throw new CampoInvalidoException("arquivo", MSG_SEM_ARQUIVO);
        }
        String tipo = TipoImagem.detectar(dados, true);
        if (tipo == null) {
            throw new CampoInvalidoException("arquivo", MSG_FORMATO);
        }
        if (dados.length > MAX_BYTES) {
            throw new CampoInvalidoException("arquivo", MSG_TAMANHO);
        }
        return new ImagemValidada(tipo, dados);
    }

    public Resumo salvarDoLogado(MultipartFile arquivo) {
        ImagemValidada imagem = validar(arquivo);
        String userId = AuthContextHelper.currentUser().getId();
        String clinicaId = AuthContextHelper.currentClinicaId();
        LocalDateTime agora = LocalDateTime.now(com.example.demo.util.FusoBrasil.ZONA).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        String contaId = AuthContextHelper.currentUser().getContaId();
        if (contaId != null) {
            mongoTemplate.save(com.example.demo.model.FotoConta.builder().contaId(contaId).tipo(imagem.tipo()).dados(imagem.dados())
                    .atualizadoEm(agora).build());
            marcarConta(contaId, agora);
            return new Resumo(imagem.tipo(), imagem.dados().length, agora);
        }
        mongoTemplate.save(FotoUsuario.builder().userId(userId).clinicaId(clinicaId).tipo(imagem.tipo()).dados(imagem.dados())
                .atualizadoEm(agora).build());
        marcar(userId, clinicaId, agora);
        return new Resumo(imagem.tipo(), imagem.dados().length, agora);
    }

    private void marcar(String userId, String clinicaId, LocalDateTime atualizadaEm) {
        Query doUsuario = Query.query(Criteria.where("_id").is(userId).and("clinicaId").is(clinicaId));
        mongoTemplate.updateFirst(doUsuario, atualizadaEm == null ? new Update().unset("fotoAtualizadaEm")
                : new Update().set("fotoAtualizadaEm", atualizadaEm), com.example.demo.model.User.class);
    }

    /** Foto da conta: grava a data na Conta e em todos os vínculos dela (o campo fotoAtualizadaEm das listagens). */
    private void marcarConta(String contaId, LocalDateTime atualizadaEm) {
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(contaId)), atualizadaEm == null
                ? new Update().unset("fotoAtualizadaEm") : new Update().set("fotoAtualizadaEm", atualizadaEm), com.example.demo.model.Conta.class);
        mongoTemplate.updateMulti(Query.query(Criteria.where("contaId").is(contaId)), atualizadaEm == null
                ? new Update().unset("fotoAtualizadaEm") : new Update().set("fotoAtualizadaEm", atualizadaEm), com.example.demo.model.User.class);
    }

    public void removerDoLogado() {
        String contaId = AuthContextHelper.currentUser().getContaId();
        if (contaId != null) {
            mongoTemplate.remove(Query.query(Criteria.where("_id").is(contaId)), com.example.demo.model.FotoConta.class);
            marcarConta(contaId, null);
            return;
        }
        String userId = AuthContextHelper.currentUser().getId();
        String clinicaId = AuthContextHelper.currentClinicaId();
        mongoTemplate.remove(Query.query(Criteria.where("_id").is(userId).and("clinicaId").is(clinicaId)), FotoUsuario.class);
        marcar(userId, clinicaId, null);
    }
}
