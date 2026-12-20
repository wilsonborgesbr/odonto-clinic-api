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
}
