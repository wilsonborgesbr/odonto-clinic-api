package com.example.demo.controller;

import com.example.demo.enums.StatusAgendamentoEnum;
import com.example.demo.model.Agendamento;
import com.example.demo.service.AgendamentoService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/agendamentos")
@Tag(name = "Agendamento", description = "Endpoints para gerenciamento de agendamentos de consultas")
public class AgendamentoController {

    @Autowired
    private AgendamentoService agendamentoService;

    @PostMapping
    public ResponseEntity<Agendamento> criar(@RequestBody @Valid Agendamento agendamento) {
        Agendamento novoAgendamento = agendamentoService.criar(agendamento);
        return ResponseEntity.status(HttpStatus.CREATED).body(novoAgendamento);
    }

    @GetMapping
    public ResponseEntity<Page<Agendamento>> listarTodos(
            @PageableDefault(size = 20, sort = {"dataHoraInicio", "id"}) Pageable pageable,
            @RequestParam(value = "de", required = false) String de,
            @RequestParam(value = "ate", required = false) String ate) {
        Page<Agendamento> agendamentos = agendamentoService.listarTodos(pageable, de, ate);
        return ResponseEntity.ok(agendamentos);
    }

    @GetMapping("/paciente/{pacienteId}")
    public ResponseEntity<List<Agendamento>> listarPorPaciente(@PathVariable String pacienteId) {
        List<Agendamento> agendamentos = agendamentoService.listarPorPaciente(pacienteId);
        return ResponseEntity.ok(agendamentos);
    }

    @GetMapping("/dentista/{dentistaId}")
    public ResponseEntity<List<Agendamento>> listarPorDentista(@PathVariable String dentistaId) {
        List<Agendamento> agendamentos = agendamentoService.listarPorDentista(dentistaId);
        return ResponseEntity.ok(agendamentos);
    }

    @GetMapping("/status/{status}")
    public ResponseEntity<List<Agendamento>> listarPorStatus(@PathVariable StatusAgendamentoEnum status) {
        List<Agendamento> agendamentos = agendamentoService.listarPorStatus(status);
        return ResponseEntity.ok(agendamentos);
    }

    /** Para marcar a consulta de um item aprovado: sem valores (docs/plano-orcamento-paciente.md, seção 3). */
    @GetMapping("/procedimentos-aprovados")
    public ResponseEntity<List<com.example.demo.dto.ProcedimentoAprovadoDTO>> procedimentosAprovados(
            @RequestParam String pacienteId) {
        return ResponseEntity.ok(agendamentoService.procedimentosAprovados(pacienteId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Agendamento> buscarPorId(@PathVariable String id) {
        Agendamento agendamento = agendamentoService.buscarPorId(id);
        return ResponseEntity.ok(agendamento);
    }

    /** Registra a confirmação enviada pelo WhatsApp (docs/contrato-confirmacao-whatsapp.md). */
    @PostMapping("/{id}/confirmacao-enviada")
    public ResponseEntity<Agendamento> confirmacaoEnviada(@PathVariable String id) {
        return ResponseEntity.ok(agendamentoService.registrarConfirmacaoEnviada(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Agendamento> atualizar(@PathVariable String id, @RequestBody @Valid Agendamento agendamento) {
        Agendamento agendamentoAtualizado = agendamentoService.atualizar(id, agendamento);
        return ResponseEntity.ok(agendamentoAtualizado);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deletar(@PathVariable String id) {
        agendamentoService.deletar(id);
        return ResponseEntity.noContent().build();
    }
}
