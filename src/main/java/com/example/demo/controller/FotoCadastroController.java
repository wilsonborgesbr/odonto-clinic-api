package com.example.demo.controller;

import com.example.demo.service.FotoCadastroService;
import com.example.demo.service.FotoCadastroService.Cadastro;
import com.example.demo.service.FotoUsuarioService;
import com.example.demo.util.CacheDeFoto;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Fotos de dentistas, funcionários e pacientes (docs/contrato-fotos-cadastros.md); permissões no SecurityConfig. */
@RestController
public class FotoCadastroController {

    private static final String DENTISTA = "/api/dentistas/{id}/foto";
    private static final String FUNCIONARIO = "/api/funcionarios/{id}/foto";
    private static final String PACIENTE = "/api/pacientes/{id}/foto";

    private final FotoCadastroService service;

    public FotoCadastroController(FotoCadastroService service) {
        this.service = service;
    }

    @GetMapping(DENTISTA)
    public ResponseEntity<byte[]> dentista(@PathVariable String id, @RequestParam(value = "v", required = false) String v) {
        return imagem(service.buscar(Cadastro.DENTISTA, id), v);
    }

    @GetMapping(FUNCIONARIO)
    public ResponseEntity<byte[]> funcionario(@PathVariable String id, @RequestParam(value = "v", required = false) String v) {
        return imagem(service.buscar(Cadastro.FUNCIONARIO, id), v);
    }

    @GetMapping(PACIENTE)
    public ResponseEntity<byte[]> paciente(@PathVariable String id, @RequestParam(value = "v", required = false) String v) {
        return imagem(service.buscar(Cadastro.PACIENTE, id), v);
    }

    @PutMapping(value = DENTISTA, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FotoUsuarioService.Resumo> salvarDentista(@PathVariable String id,
            @RequestParam(value = "arquivo", required = false) MultipartFile arquivo) {
        return ResponseEntity.ok(service.salvar(Cadastro.DENTISTA, id, arquivo));
    }

    @PutMapping(value = FUNCIONARIO, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FotoUsuarioService.Resumo> salvarFuncionario(@PathVariable String id,
            @RequestParam(value = "arquivo", required = false) MultipartFile arquivo) {
        return ResponseEntity.ok(service.salvar(Cadastro.FUNCIONARIO, id, arquivo));
    }

    @PutMapping(value = PACIENTE, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FotoUsuarioService.Resumo> salvarPaciente(@PathVariable String id,
            @RequestParam(value = "arquivo", required = false) MultipartFile arquivo) {
        return ResponseEntity.ok(service.salvar(Cadastro.PACIENTE, id, arquivo));
    }

    @DeleteMapping(DENTISTA)
    public ResponseEntity<Void> removerDentista(@PathVariable String id) {
        service.remover(Cadastro.DENTISTA, id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping(FUNCIONARIO)
    public ResponseEntity<Void> removerFuncionario(@PathVariable String id) {
        service.remover(Cadastro.FUNCIONARIO, id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping(PACIENTE)
    public ResponseEntity<Void> removerPaciente(@PathVariable String id) {
        service.remover(Cadastro.PACIENTE, id);
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<byte[]> imagem(FotoCadastroService.Imagem foto, String versao) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(foto.tipo())).cacheControl(CacheDeFoto.para(versao))
                .body(foto.dados());
    }
}
