package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.NotaFiscalAsaasService;
import com.example.demo.dto.NotaFiscalAsaasDTOs.EmitirNotaRequest;
import com.example.demo.dto.NotaFiscalAsaasDTOs.NotaFiscalResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.NotasDaContaResponse;
import com.example.demo.dto.NotaFiscalAsaasDTOs.PaginaNotasResponse;
import com.example.demo.security.AuthContextHelper;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * NFS-e das contas a receber pelo Asaas da clínica (docs/contrato-asaas-nfse.md, seção 5). Permissão
 * EMITIR_NOTA_FISCAL; só Pro e Master (trava no {@code AssinaturaFilter}). Nota de outra clínica responde 404.
 */
@RestController
@RequestMapping("/api/financeiro/asaas/notas")
public class AsaasNotaFiscalController {

    private final NotaFiscalAsaasService service;

    public AsaasNotaFiscalController(NotaFiscalAsaasService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<NotaFiscalResponse> emitir(@Valid @RequestBody EmitirNotaRequest req) {
        return ResponseEntity.ok(service.emitir(AuthContextHelper.currentUser(), req));
    }

    @GetMapping
    public ResponseEntity<PaginaNotasResponse> listar(
            @RequestParam(required = false) String pacienteId,
            @RequestParam(required = false) String contaReceberId,
            @RequestParam(required = false) String contaReceberIds,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate de,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate ate,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "20") int tamanho) {
        if (contaReceberIds != null) {
            if (pacienteId != null || contaReceberId != null || de != null || ate != null) {
                throw new com.example.demo.exception.CampoInvalidoException("contaReceberIds",
                        "A consulta por várias contas não aceita os filtros de paciente, conta ou período.");
            }
            // Uma nota por conta (ativa ou a mais recente), sem paginação: o selo da lista de contas a receber
            return ResponseEntity.ok(service.porContas(AuthContextHelper.currentUser(), contaReceberIds));
        }
        return ResponseEntity.ok(service.listar(AuthContextHelper.currentUser(), pacienteId, contaReceberId, de, ate, pagina, tamanho));
    }

    @GetMapping("/conta/{contaReceberId}")
    public ResponseEntity<NotasDaContaResponse> porConta(@PathVariable String contaReceberId) {
        return ResponseEntity.ok(service.porConta(AuthContextHelper.currentUser(), contaReceberId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<NotaFiscalResponse> consultar(@PathVariable String id) {
        return ResponseEntity.ok(service.consultar(AuthContextHelper.currentUser(), id));
    }

    /** Botão Atualizar situação: lê a nota no Asaas. */
    @PostMapping("/{id}/atualizar")
    public ResponseEntity<NotaFiscalResponse> atualizar(@PathVariable String id) {
        return ResponseEntity.ok(service.atualizar(AuthContextHelper.currentUser(), id));
    }

    @PostMapping("/{id}/cancelar")
    public ResponseEntity<NotaFiscalResponse> cancelar(@PathVariable String id) {
        return ResponseEntity.ok(service.cancelar(AuthContextHelper.currentUser(), id));
    }
}
