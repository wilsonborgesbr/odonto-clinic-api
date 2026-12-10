package com.example.demo.controller;

import com.example.demo.dto.VersaoFinanceiroResponse;
import com.example.demo.service.VersaoFinanceiroService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/financeiro/versao")
public class VersaoFinanceiroController {

    private final VersaoFinanceiroService versoes;

    public VersaoFinanceiroController(VersaoFinanceiroService versoes) {
        this.versoes = versoes;
    }

    @GetMapping
    public ResponseEntity<VersaoFinanceiroResponse> atual() {
        return ResponseEntity.ok(versoes.atual());
    }
}
