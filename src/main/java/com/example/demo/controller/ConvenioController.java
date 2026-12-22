package com.example.demo.controller;

import com.example.demo.dto.ConvenioDTOs;

import com.example.demo.model.Convenio;
import com.example.demo.service.ConvenioService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/convenios")
@Tag(name = "Convenio", description = "Endpoints para gerenciamento de convênios odontológicos")
public class ConvenioController {

    @Autowired
    private ConvenioService convenioService;

    @PostMapping
    public ResponseEntity<Convenio> criar(@RequestBody @Valid Convenio convenio) {
        Convenio novoConvenio = convenioService.criar(convenio);
        return ResponseEntity.status(HttpStatus.CREATED).body(novoConvenio);
    }

    @GetMapping
    public ResponseEntity<List<Convenio>> listarTodos() {
        List<Convenio> convenios = convenioService.listarTodos();
        return ResponseEntity.ok(convenios);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Convenio> buscarPorId(@PathVariable String id) {
        Convenio convenio = convenioService.buscarPorId(id);
        return ResponseEntity.ok(convenio);
    }

    @PutMapping("/{id}")
    public ResponseEntity<Convenio> atualizar(@PathVariable String id, @RequestBody @Valid Convenio convenio) {
        Convenio convenioAtualizado = convenioService.atualizar(id, convenio);
        return ResponseEntity.ok(convenioAtualizado);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deletar(@PathVariable String id) {
        convenioService.deletar(id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}/tabela-valores")
    public ResponseEntity<Convenio> alterarTabela(@PathVariable String id, @RequestBody(required = false) ConvenioDTOs.AlterarTabela pedido) {
        return ResponseEntity.ok(convenioService.alterarTabela(id, pedido));
    }

    @PostMapping("/{id}/tabela-valores/copiar")
    public ResponseEntity<Convenio> copiarTabela(@PathVariable String id, @RequestBody(required = false) ConvenioDTOs.CopiarTabela pedido) {
        return ResponseEntity.ok(convenioService.copiarTabela(id, pedido));
    }

    @PostMapping("/{id}/tabela-valores/reajuste")
    public ResponseEntity<ConvenioDTOs.ReajusteConvenio> reajustarTabela(@PathVariable String id,
                                                                         @RequestBody(required = false) ConvenioDTOs.Reajuste pedido) {
        return ResponseEntity.ok(convenioService.reajustarTabela(id, pedido));
    }

    @GetMapping("/{id}/tabela-valores/historico")
    public ResponseEntity<java.util.List<ConvenioDTOs.ResumoVersao>> historico(@PathVariable String id) {
        return ResponseEntity.ok(convenioService.historico(id));
    }

    @GetMapping("/{id}/tabela-valores/historico/{versaoId}")
    public ResponseEntity<ConvenioDTOs.DetalheVersao> versao(@PathVariable String id, @PathVariable String versaoId) {
        return ResponseEntity.ok(convenioService.versao(id, versaoId));
    }

    @PatchMapping("/{id}/reativar")
    public ResponseEntity<Convenio> reativar(@PathVariable String id) {
        Convenio convenio = convenioService.reativar(id);
        return ResponseEntity.ok(convenio);
    }
}
