package com.example.demo.controller;

import com.example.demo.dto.ConvenioDTOs;
import com.example.demo.service.TabelaParticularService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/clinica/tabela-valores-particular")
public class TabelaParticularController {

    private final TabelaParticularService service;

    public TabelaParticularController(TabelaParticularService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ConvenioDTOs.TabelaParticular> consultar() {
        return ResponseEntity.ok(service.consultar());
    }

    @PutMapping
    public ResponseEntity<ConvenioDTOs.TabelaParticular> alterar(@RequestBody(required = false) ConvenioDTOs.AlterarTabela pedido) {
        return ResponseEntity.ok(service.alterar(pedido));
    }

    @org.springframework.web.bind.annotation.PostMapping("/reajuste")
    public ResponseEntity<ConvenioDTOs.ReajusteParticular> reajustar(@RequestBody(required = false) ConvenioDTOs.Reajuste pedido) {
        return ResponseEntity.ok(service.reajustar(pedido));
    }

    @GetMapping("/historico")
    public ResponseEntity<java.util.List<ConvenioDTOs.ResumoVersao>> historico() {
        return ResponseEntity.ok(service.historico());
    }

    @GetMapping("/historico/{versaoId}")
    public ResponseEntity<ConvenioDTOs.DetalheVersao> versao(@org.springframework.web.bind.annotation.PathVariable String versaoId) {
        return ResponseEntity.ok(service.versao(versaoId));
    }
}
