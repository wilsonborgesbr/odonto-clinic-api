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
    static final String MSG_NAO_CADASTRADO = "Logotipo não cadastrado.";


    public record Resumo(String tipo, long tamanhoBytes, LocalDateTime atualizadoEm) {}

    private final MongoTemplate mongoTemplate;
    private final DenominacaoService denominacaoService;

    public LogoClinicaService(MongoTemplate mongoTemplate, DenominacaoService denominacaoService) {
        this.mongoTemplate = mongoTemplate;
        this.denominacaoService = denominacaoService;
    }

    static String msgSoDono(com.example.demo.enums.DenominacaoEnum termo) {
        return "Somente o proprietário ou sócio pode alterar o logotipo " + termo.da() + ".";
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
        String tipo = com.example.demo.util.TipoImagem.detectar(dados, false);
        if (tipo == null) {
            throw new CampoInvalidoException("arquivo", MSG_FORMATO);
        }
        if (dados.length > MAX_BYTES) {
            throw new CampoInvalidoException("arquivo", MSG_TAMANHO);
        }
        LogoClinica logo = mongoTemplate.save(LogoClinica.builder().clinicaId(AuthContextHelper.currentClinicaId()).tipo(tipo)
                .dados(dados).atualizadoEm(LocalDateTime.now(com.example.demo.util.FusoBrasil.ZONA)).build());
        return new Resumo(logo.getTipo(), dados.length, logo.getAtualizadoEm());
    }

    public void remover() {
        exigirDono();
        mongoTemplate.remove(Query.query(Criteria.where("_id").is(AuthContextHelper.currentClinicaId())), LogoClinica.class);
    }

    private void exigirDono() {
        User quem = AuthContextHelper.currentUser();
        if (!quem.temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, msgSoDono(denominacaoService.daClinica(quem.getClinicaId())));
        }
    }

}
