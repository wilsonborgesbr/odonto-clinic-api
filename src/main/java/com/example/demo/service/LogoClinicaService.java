package com.example.demo.service;

import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.LogoClinica;
import com.example.demo.model.User;
import com.example.demo.security.AuthContextHelper;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.LocalDateTime;

/** Logotipo da clínica: PNG ou JPEG conferido pela assinatura do arquivo, até 500 KB, só proprietário ou sócio altera. */
@Service
public class LogoClinicaService {

    public static final int MAX_BYTES = 500 * 1024;
    public static final String MSG_TAMANHO = "O logotipo deve ter no máximo 500 KB.";
    static final String MSG_SEM_ARQUIVO = "Selecione o arquivo do logotipo.";
    static final String MSG_FORMATO = "Formato não aceito. Envie uma imagem PNG ou JPEG.";
    static final String MSG_SO_DONO = "Somente o proprietário ou sócio pode alterar o logotipo da clínica.";
    static final String MSG_NAO_CADASTRADO = "Logotipo não cadastrado.";

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    public record Resumo(String tipo, long tamanhoBytes, LocalDateTime atualizadoEm) {}

    private final MongoTemplate mongoTemplate;

    public LogoClinicaService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public LogoClinica buscar() {
        LogoClinica logo = mongoTemplate.findById(AuthContextHelper.currentClinicaId(), LogoClinica.class);
        if (logo == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NAO_CADASTRADO);
        }
        return logo;
    }

    public Resumo salvar(MultipartFile arquivo) {
        exigirDono();
        if (arquivo != null && arquivo.getSize() > MAX_BYTES) {
            // Confere o tamanho antes de carregar o arquivo na memória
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
        String tipo = comeca(dados, PNG) ? "image/png" : comeca(dados, JPEG) ? "image/jpeg" : null;
        if (tipo == null) {
            throw new CampoInvalidoException("arquivo", MSG_FORMATO);
        }
        if (dados.length > MAX_BYTES) {
            throw new CampoInvalidoException("arquivo", MSG_TAMANHO);
        }
        LogoClinica logo = mongoTemplate.save(LogoClinica.builder().clinicaId(AuthContextHelper.currentClinicaId()).tipo(tipo)
                .dados(dados).atualizadoEm(LocalDateTime.now()).build());
        return new Resumo(logo.getTipo(), dados.length, logo.getAtualizadoEm());
    }

    public void remover() {
        exigirDono();
        mongoTemplate.remove(Query.query(Criteria.where("_id").is(AuthContextHelper.currentClinicaId())), LogoClinica.class);
    }

    private static void exigirDono() {
        User quem = AuthContextHelper.currentUser();
        if (!quem.temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_SO_DONO);
        }
    }

    private static boolean comeca(byte[] dados, byte[] assinatura) {
        if (dados.length < assinatura.length) {
            return false;
        }
        for (int i = 0; i < assinatura.length; i++) {
            if (dados[i] != assinatura[i]) {
                return false;
            }
        }
        return true;
    }
}
