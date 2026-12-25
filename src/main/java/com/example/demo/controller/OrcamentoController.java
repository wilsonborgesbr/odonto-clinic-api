package com.example.demo.controller;

import com.example.demo.dto.OrcamentoDTOs;
import com.example.demo.service.OrcamentoAprovacaoService;
import com.example.demo.service.OrcamentoService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Orçamento do paciente (docs/plano-orcamento-paciente.md, seção 3). */
@RestController
@RequestMapping("/api/orcamentos")
public class OrcamentoController {

    private final OrcamentoService service;

    private final OrcamentoAprovacaoService aprovacoes;

    public OrcamentoController(OrcamentoService service, OrcamentoAprovacaoService aprovacoes) {
        this.service = service;
        this.aprovacoes = aprovacoes;
    }

    @PostMapping("/{id}/aprovacao/previa")
    public ResponseEntity<OrcamentoDTOs.Previa> previa(@PathVariable String id,
            @RequestBody(required = false) OrcamentoDTOs.Aprovar pedido) {
        return ResponseEntity.ok(aprovacoes.previa(id, pedido));
    }

    /** Sem corpo, conclui uma aprovação interrompida. */
    @PostMapping("/{id}/aprovar")
    public ResponseEntity<OrcamentoDTOs.Aprovado> aprovar(@PathVariable String id,
            @RequestBody(required = false) OrcamentoDTOs.Aprovar pedido) {
        return ResponseEntity.ok(aprovacoes.aprovar(id, pedido));
    }

    @PostMapping("/{id}/desfazer-aprovacao")
    public ResponseEntity<OrcamentoDTOs.Detalhe> desfazer(@PathVariable String id) {
        return ResponseEntity.ok(aprovacoes.desfazer(id));
    }

    @GetMapping
    public ResponseEntity<List<OrcamentoDTOs.Resumo>> listar(@RequestParam String pacienteId) {
        return ResponseEntity.ok(service.listar(pacienteId));
    }

    @GetMapping("/procedimentos-disponiveis")
    public ResponseEntity<List<OrcamentoDTOs.ProcedimentoDisponivel>> procedimentosDisponiveis(@RequestParam String pacienteId) {
        return ResponseEntity.ok(service.procedimentosDisponiveis(pacienteId));
    }

    @GetMapping("/configuracao")
    public ResponseEntity<OrcamentoDTOs.Configuracao> configuracao() {
        return ResponseEntity.ok(service.configuracao());
    }

    @PutMapping("/configuracao")
    public ResponseEntity<OrcamentoDTOs.Configuracao> configurar(@RequestBody @Valid OrcamentoDTOs.Configuracao pedido) {
        return ResponseEntity.ok(service.configurar(pedido));
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrcamentoDTOs.Detalhe> consultar(@PathVariable String id) {
        return ResponseEntity.ok(service.consultar(id));
    }

    @PostMapping
    public ResponseEntity<OrcamentoDTOs.Detalhe> criar(@RequestBody @Valid OrcamentoDTOs.Rascunho pedido) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.criar(pedido));
    }

    @PutMapping("/{id}")
    public ResponseEntity<OrcamentoDTOs.Detalhe> editar(@PathVariable String id,
                                                        @RequestBody @Valid OrcamentoDTOs.Rascunho pedido) {
        return ResponseEntity.ok(service.editar(id, pedido));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> excluir(@PathVariable String id, @RequestParam(required = false) Long revisao) {
        service.excluir(id, revisao);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/enviar")
    public ResponseEntity<OrcamentoDTOs.Detalhe> enviar(@PathVariable String id,
            @RequestBody(required = false) OrcamentoDTOs.Envio pedido) {
        return ResponseEntity.ok(service.enviar(id, pedido == null ? null : pedido.revisao()));
    }

    @PostMapping("/{id}/envios-whatsapp")
    public ResponseEntity<OrcamentoDTOs.Detalhe> registrarWhatsapp(@PathVariable String id) {
        return ResponseEntity.ok(service.registrarWhatsapp(id));
    }

    @PostMapping("/{id}/nova-versao")
    public ResponseEntity<OrcamentoDTOs.Detalhe> novaVersao(@PathVariable String id) {
        return ResponseEntity.ok(service.novaVersao(id));
    }

    @PostMapping("/{id}/duplicar")
    public ResponseEntity<OrcamentoDTOs.Detalhe> duplicar(@PathVariable String id,
            @RequestBody(required = false) OrcamentoDTOs.Duplicacao pedido) {
        boolean somenteNaoAprovados = pedido != null && Boolean.TRUE.equals(pedido.somenteNaoAprovados());
        return ResponseEntity.status(HttpStatus.CREATED).body(service.duplicar(id, somenteNaoAprovados));
    }

    @PostMapping("/{id}/recusar")
    public ResponseEntity<OrcamentoDTOs.Detalhe> recusar(@PathVariable String id,
                                                         @RequestBody @Valid OrcamentoDTOs.Recusa pedido) {
        return ResponseEntity.ok(service.recusar(id, pedido));
    }

    @PostMapping("/{id}/reabrir")
    public ResponseEntity<OrcamentoDTOs.Detalhe> reabrir(@PathVariable String id) {
        return ResponseEntity.ok(service.reabrir(id));
    }
}
