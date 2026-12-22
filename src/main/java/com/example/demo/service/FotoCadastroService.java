package com.example.demo.service;

import com.example.demo.armazenamento.ArmazenamentoArquivos;
import com.example.demo.model.Dentista;
import com.example.demo.model.FotoCadastro;
import com.example.demo.model.Funcionario;
import com.example.demo.model.Paciente;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FusoBrasil;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Fotos de dentistas e funcionários (MongoDB, cadastro_fotos) e de pacientes (armazenamento de arquivos: local ou R2).
 * Sempre isoladas por clinicaId; inativar o cadastro não apaga a foto (docs/contrato-fotos-cadastros.md).
 */
@Service
public class FotoCadastroService {

    public enum Cadastro {
        DENTISTA(Dentista.class, "Dentista não encontrado."),
        FUNCIONARIO(Funcionario.class, "Funcionário não encontrado."),
        PACIENTE(Paciente.class, "Paciente não encontrado.");

        private final Class<?> entidade;
        private final String naoEncontrado;

        Cadastro(Class<?> entidade, String naoEncontrado) {
            this.entidade = entidade;
            this.naoEncontrado = naoEncontrado;
        }
    }

    public record Imagem(String tipo, byte[] dados) {}

    private final MongoTemplate mongoTemplate;
    private final ArmazenamentoArquivos armazenamento;

    public FotoCadastroService(MongoTemplate mongoTemplate, ArmazenamentoArquivos armazenamento) {
        this.mongoTemplate = mongoTemplate;
        this.armazenamento = armazenamento;
    }

    public Imagem buscar(Cadastro cadastro, String id) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        exigirCadastro(cadastro, id, clinicaId, false);
        if (cadastro == Cadastro.PACIENTE) {
            return armazenamento.ler(chavePaciente(clinicaId, id)).map(a -> new Imagem(a.tipo(), a.dados()))
                    .orElseThrow(FotoCadastroService::naoCadastrada);
        }
        FotoCadastro foto = mongoTemplate.findOne(daClinica(idFoto(cadastro, id), clinicaId), FotoCadastro.class);
        if (foto == null) {
            throw naoCadastrada();
        }
        return new Imagem(foto.getTipo(), foto.getDados());
    }

    public FotoUsuarioService.Resumo salvar(Cadastro cadastro, String id, MultipartFile arquivo) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        exigirCadastro(cadastro, id, clinicaId, true);
        FotoUsuarioService.ImagemValidada imagem = FotoUsuarioService.validar(arquivo);
        LocalDateTime agora = LocalDateTime.now(FusoBrasil.ZONA).truncatedTo(ChronoUnit.MILLIS);
        if (cadastro == Cadastro.PACIENTE) {
            armazenamento.gravar(chavePaciente(clinicaId, id), imagem.dados(), imagem.tipo());
        } else {
            mongoTemplate.save(FotoCadastro.builder().id(idFoto(cadastro, id)).clinicaId(clinicaId).tipo(imagem.tipo())
                    .dados(imagem.dados()).atualizadoEm(agora).build());
        }
        marcar(cadastro, id, clinicaId, new Update().set("fotoAtualizadaEm", agora));
        return new FotoUsuarioService.Resumo(imagem.tipo(), imagem.dados().length, agora);
    }

    public void remover(Cadastro cadastro, String id) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        exigirCadastro(cadastro, id, clinicaId, false);
        if (cadastro == Cadastro.PACIENTE) {
            armazenamento.apagar(chavePaciente(clinicaId, id));
        } else {
            mongoTemplate.remove(daClinica(idFoto(cadastro, id), clinicaId), FotoCadastro.class);
        }
        marcar(cadastro, id, clinicaId, new Update().unset("fotoAtualizadaEm"));
    }

    static String chavePaciente(String clinicaId, String pacienteId) {
        return "clinicas/" + clinicaId + "/pacientes/" + pacienteId + "/foto";
    }

    private static String idFoto(Cadastro cadastro, String id) {
        return cadastro.name() + ":" + id;
    }

    private static Query daClinica(String id, String clinicaId) {
        return Query.query(Criteria.where("_id").is(id).and("clinicaId").is(clinicaId));
    }

    /** Cadastro da clínica do logado; para enviar a foto, também ativo. Outra clínica ou inexistente: 404. */
    private void exigirCadastro(Cadastro cadastro, String id, String clinicaId, boolean ativo) {
        Query q = daClinica(id, clinicaId);
        if (ativo) {
            q.addCriteria(Criteria.where("ativo").is(true));
        }
        if (id == null || !id.matches("[A-Za-z0-9_-]+") || !mongoTemplate.exists(q, cadastro.entidade)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, cadastro.naoEncontrado);
        }
    }

    private void marcar(Cadastro cadastro, String id, String clinicaId, Update update) {
        mongoTemplate.updateFirst(daClinica(id, clinicaId), update, cadastro.entidade);
    }

    private static ResponseStatusException naoCadastrada() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, FotoUsuarioService.MSG_NAO_CADASTRADA);
    }
}
