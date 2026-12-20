package com.example.demo.controller;

import com.example.demo.dto.ConvenioDTOs;
import com.example.demo.dto.RegistrarRecebimentoRequest;
import com.example.demo.service.ContaReceberConvenioService;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.model.ContaReceber;
import com.example.demo.service.ContaReceberService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/contas-receber")
@Tag(name = "Contas a Receber", description = "Endpoints para gerenciamento de receitas e contas a receber dos pacientes")
public class ContaReceberController {

    @Autowired
    private ContaReceberService contaReceberService;

    @Autowired
    private ContaReceberConvenioService contasDeConvenio;

    @PostMapping
    public ResponseEntity<ContaReceber> criar(@RequestBody @Valid ContaReceber conta) {
        ContaReceber novaConta = contaReceberService.criar(conta);
        return ResponseEntity.status(HttpStatus.CREATED).body(novaConta);
    }

    @GetMapping
    public ResponseEntity<List<ContaReceber>> listarTodas(@RequestParam(required = false) String convenioId) {
        return ResponseEntity.ok(contaReceberService.listarTodas(convenioId));
    }

    @GetMapping("/convenios/resumo")
    public ResponseEntity<ConvenioDTOs.ResumoAReceber> resumoPorConvenio(@RequestParam(required = false) String de,
                                                                         @RequestParam(required = false) String ate) {
        return ResponseEntity.ok(contasDeConvenio.resumo(de, ate));
    }

    @PostMapping("/convenios/{convenioId}/baixa-lote")
    public ResponseEntity<ConvenioDTOs.LoteBaixado> baixarLote(@PathVariable String convenioId,
                                                               @RequestBody(required = false) ConvenioDTOs.BaixaLote pedido) {
        return ResponseEntity.ok(contasDeConvenio.baixarLote(convenioId, pedido));
    }

    @GetMapping("/paciente/{pacienteId}")
    public ResponseEntity<List<ContaReceber>> buscarPorPaciente(@PathVariable String pacienteId) {
        List<ContaReceber> contas = contaReceberService.buscarPorPaciente(pacienteId);
        return ResponseEntity.ok(contas);
    }

    @GetMapping("/status/{status}")
    public ResponseEntity<List<ContaReceber>> buscarPorStatus(@PathVariable StatusFinanceiroEnum status) {
        List<ContaReceber> contas = contaReceberService.buscarPorStatus(status);
        return ResponseEntity.ok(contas);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ContaReceber> buscarPorId(@PathVariable String id) {
        ContaReceber conta = contaReceberService.buscarPorId(id);
        return ResponseEntity.ok(conta);
    }

    @PutMapping("/{id}")
    public ResponseEntity<ContaReceber> atualizar(@PathVariable String id, @RequestBody @Valid ContaReceber conta) {
        ContaReceber contaAtualizada = contaReceberService.atualizar(id, conta);
        return ResponseEntity.ok(contaAtualizada);
    }

    /**
     * Corpo JSON {@code {valor, formaPagamento, data}}. O contrato antigo ({@code ?valor=} sem corpo) continua valendo,
     * sem forma de pagamento; com corpo, o corpo manda.
     */
    @PatchMapping("/{id}/pagamento")
    public ResponseEntity<ContaReceber> registrarPagamento(
            @PathVariable String id,
            @RequestParam(value = "valor", required = false) Double valor,
            @RequestBody(required = false) @Valid RegistrarRecebimentoRequest corpo) {
        ContaReceber contaAtualizada = corpo != null
                ? contaReceberService.registrarPagamento(id, corpo.valor(), corpo.formaPagamento(), corpo.data())
                : contaReceberService.registrarPagamento(id, valor);
        return ResponseEntity.ok(contaAtualizada);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deletar(@PathVariable String id) {
        contaReceberService.deletar(id);
        return ResponseEntity.noContent().build();
    }
}
