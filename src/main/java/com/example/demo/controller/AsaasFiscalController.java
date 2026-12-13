package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.ConfiguracaoFiscalAsaasService;
import com.example.demo.dto.NotaFiscalAsaasDTOs.PadroesFiscaisRequest;
import com.example.demo.dto.NotaFiscalAsaasDTOs.PadroesFiscaisResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.ServicosMunicipaisResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.SituacaoFiscalResponse;
import com.example.demo.security.AuthContextHelper;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Configuração de NFS-e da clínica (docs/contrato-asaas-nfse.md). Só proprietário e sócio (no serviço), só Pro e
 * Master (trava no {@code AssinaturaFilter}). Certificado e senha da prefeitura nunca passam por aqui.
 */
@RestController
@RequestMapping("/api/financeiro/asaas/fiscal")
public class AsaasFiscalController {

    private final ConfiguracaoFiscalAsaasService service;

    public AsaasFiscalController(ConfiguracaoFiscalAsaasService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<SituacaoFiscalResponse> situacao() {
        return ResponseEntity.ok(service.situacao(AuthContextHelper.currentUser()));
    }

    @PutMapping
    public ResponseEntity<PadroesFiscaisResponse> salvar(@RequestBody @Valid PadroesFiscaisRequest pedido) {
        return ResponseEntity.ok(service.salvar(AuthContextHelper.currentUser(), pedido));
    }

    @GetMapping("/servicos")
    public ResponseEntity<ServicosMunicipaisResponse> servicos(@RequestParam(required = false) String busca,
                                                               @RequestParam(defaultValue = "0") int pagina,
                                                               @RequestParam(defaultValue = "20") int tamanho) {
        return ResponseEntity.ok(service.servicos(AuthContextHelper.currentUser(), busca, pagina, tamanho));
    }
}
