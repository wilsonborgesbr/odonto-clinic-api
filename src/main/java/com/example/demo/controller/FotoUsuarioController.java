package com.example.demo.controller;

import com.example.demo.model.FotoUsuario;
import com.example.demo.service.FotoUsuarioService;
import com.example.demo.util.CacheDeFoto;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Foto de perfil do usuário (docs/contrato-foto-perfil.md): todo logado lê as da clínica; cada um altera a própria. */
@RestController
@RequestMapping("/api/usuarios")
public class FotoUsuarioController {

    private final FotoUsuarioService service;

    public FotoUsuarioController(FotoUsuarioService service) {
        this.service = service;
    }

    @GetMapping("/me/foto")
    public ResponseEntity<byte[]> minha(@RequestParam(value = "v", required = false) String v) {
        return imagem(service.buscarDoLogado(), v);
    }

    @GetMapping("/{id}/foto")
    public ResponseEntity<byte[]> deUsuario(@PathVariable String id, @RequestParam(value = "v", required = false) String v) {
        return imagem(service.buscar(id), v);
    }

    @PutMapping(value = "/me/foto", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FotoUsuarioService.Resumo> salvar(@RequestParam(value = "arquivo", required = false) MultipartFile arquivo) {
        return ResponseEntity.ok(service.salvarDoLogado(arquivo));
    }

    @DeleteMapping("/me/foto")
    public ResponseEntity<Void> remover() {
        service.removerDoLogado();
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<byte[]> imagem(FotoUsuario foto, String versao) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(foto.getTipo())).cacheControl(CacheDeFoto.para(versao))
                .body(foto.getDados());
    }
}
