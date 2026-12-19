package com.example.demo.controller;

import com.example.demo.dto.ComissaoDTOs.AlterarBase;
import com.example.demo.dto.ComissaoDTOs.AlterarPercentualDentista;
import com.example.demo.dto.ComissaoDTOs.AlterarPercentualProcedimento;
import com.example.demo.dto.ComissaoDTOs.ComissaoProcedimento;
import com.example.demo.dto.ComissaoDTOs.Comissoes;
import com.example.demo.dto.ComissaoDTOs.ConfiguracaoComissao;
import com.example.demo.dto.ComissaoDTOs.FaturamentoPorDentista;
import com.example.demo.dto.ComissaoDTOs.Fechamento;
import com.example.demo.dto.ComissaoDTOs.NovoFechamento;
import com.example.demo.dto.ComissaoDTOs.PagarFechamento;
import com.example.demo.dto.ComissaoDTOs.PaginaFechamentos;
import com.example.demo.dto.ComissaoDTOs.PercentualDentista;
import com.example.demo.service.ComissaoService;
import com.example.demo.dto.ComissaoDTOs.AlterarRegras;
import com.example.demo.dto.ComissaoDTOs.CatalogoProcedimentos;
import com.example.demo.dto.ComissaoDTOs.RegrasDentista;
import org.springframework.web.bind.annotation.DeleteMapping;
import com.example.demo.dto.ComissaoDTOs.AlterarDiaria;
import com.example.demo.dto.ComissaoDTOs.LoteDiarias;
import com.example.demo.dto.ComissaoDTOs.ResultadoLote;
import com.example.demo.dto.ComissaoDTOs.NovaDiaria;
import com.example.demo.dto.ComissaoDTOs.Diaria;
import com.example.demo.dto.ComissaoDTOs.SugestoesDiaria;
import com.example.demo.dto.ComissaoDTOs.Diarias;
import com.example.demo.dto.ComissaoDTOs.AlterarRemuneracao;
import com.example.demo.service.DiariaDentistaService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Fase 3 dos relatórios (docs/contrato-modulo-relatorios.md, seções 14 a 22). AUDITORIA_FINANCEIRA no SecurityConfig, plano
 * no AssinaturaFilter; alterar a configuração exige, além disso, proprietário ou sócio (no serviço).
 */
@RestController
@RequestMapping("/api/relatorios")
@Tag(name = "Comissões", description = "Comissão de dentistas parceiros, fechamentos e faturamento por dentista")
public class ComissaoController {

    private final ComissaoService comissaoService;
    private final DiariaDentistaService diariaService;

    public ComissaoController(ComissaoService comissaoService, DiariaDentistaService diariaService) {
        this.comissaoService = comissaoService;
        this.diariaService = diariaService;
    }

    @GetMapping("/comissoes")
    public ResponseEntity<Comissoes> comissoes(@RequestParam(value = "de", required = false) String de,
                                               @RequestParam(value = "ate", required = false) String ate,
                                               @RequestParam(value = "dentistaId", required = false) String dentistaId) {
        return ResponseEntity.ok(comissaoService.comissoes(de, ate, dentistaId));
    }

    @PostMapping("/comissoes/fechamentos")
    public ResponseEntity<Fechamento> fechar(@RequestBody(required = false) NovoFechamento pedido) {
        return ResponseEntity.status(HttpStatus.CREATED).body(comissaoService.fechar(pedido));
    }

    @GetMapping("/comissoes/fechamentos")
    public ResponseEntity<PaginaFechamentos> fechamentos(@RequestParam(value = "dentistaId", required = false) String dentistaId,
                                                         @RequestParam(value = "status", required = false) String status,
                                                         @RequestParam(value = "pagina", required = false) Integer pagina,
                                                         @RequestParam(value = "tamanho", required = false) Integer tamanho) {
        return ResponseEntity.ok(comissaoService.fechamentos(dentistaId, status, pagina, tamanho));
    }

    @GetMapping("/comissoes/fechamentos/{id}")
    public ResponseEntity<Fechamento> fechamento(@PathVariable String id) {
        return ResponseEntity.ok(comissaoService.fechamento(id));
    }

    @PostMapping("/comissoes/fechamentos/{id}/pagar")
    public ResponseEntity<Fechamento> pagar(@PathVariable String id, @RequestBody(required = false) PagarFechamento pedido) {
        return ResponseEntity.ok(comissaoService.pagar(id, pedido));
    }

    @PostMapping("/comissoes/fechamentos/{id}/cancelar")
    public ResponseEntity<Fechamento> cancelar(@PathVariable String id) {
        return ResponseEntity.ok(comissaoService.cancelar(id));
    }

    @GetMapping("/comissoes/configuracao")
    public ResponseEntity<ConfiguracaoComissao> configuracao() {
        return ResponseEntity.ok(comissaoService.configuracao());
    }

    @PutMapping("/comissoes/configuracao")
    public ResponseEntity<ConfiguracaoComissao> alterarBase(@RequestBody(required = false) AlterarBase pedido) {
        return ResponseEntity.ok(comissaoService.alterarBase(pedido));
    }

    @PutMapping("/comissoes/dentistas/{dentistaId}")
    public ResponseEntity<PercentualDentista> alterarPercentualDentista(@PathVariable String dentistaId,
                                                                        @RequestBody(required = false) AlterarPercentualDentista pedido) {
        return ResponseEntity.ok(comissaoService.alterarPercentualDentista(dentistaId, pedido));
    }

    @PutMapping("/comissoes/dentistas/{dentistaId}/remuneracao")
    public ResponseEntity<PercentualDentista> alterarRemuneracao(@PathVariable String dentistaId,
            @RequestBody(required = false) AlterarRemuneracao pedido) {
        return ResponseEntity.ok(comissaoService.alterarRemuneracao(dentistaId, pedido));
    }

    @GetMapping("/comissoes/diarias")
    public ResponseEntity<Diarias> diarias(
            @RequestParam(value = "dentistaId", required = false) String dentistaId,
            @RequestParam(value = "de", required = false) String de, @RequestParam(value = "ate", required = false) String ate) {
        return ResponseEntity.ok(diariaService.listar(dentistaId, de, ate));
    }

    @GetMapping("/comissoes/diarias/sugestoes")
    public ResponseEntity<SugestoesDiaria> sugestoesDeDiarias(
            @RequestParam(value = "dentistaId", required = false) String dentistaId,
            @RequestParam(value = "de", required = false) String de, @RequestParam(value = "ate", required = false) String ate) {
        return ResponseEntity.ok(diariaService.sugestoes(dentistaId, de, ate));
    }

    @PostMapping("/comissoes/diarias")
    public ResponseEntity<Diaria> lancarDiaria(
            @RequestBody(required = false) NovaDiaria pedido) {
        return ResponseEntity.status(HttpStatus.CREATED).body(diariaService.lancar(pedido));
    }

    @PostMapping("/comissoes/diarias/lote")
    public ResponseEntity<ResultadoLote> lancarDiarias(
            @RequestBody(required = false) LoteDiarias pedido) {
        return ResponseEntity.status(HttpStatus.CREATED).body(diariaService.lote(pedido));
    }

    @PutMapping("/comissoes/diarias/{id}")
    public ResponseEntity<Diaria> alterarDiaria(@PathVariable String id,
            @RequestBody(required = false) AlterarDiaria pedido) {
        return ResponseEntity.ok(diariaService.alterar(id, pedido));
    }

    @DeleteMapping("/comissoes/diarias/{id}")
    public ResponseEntity<Void> excluirDiaria(@PathVariable String id) {
        diariaService.excluir(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/comissoes/catalogo-procedimentos")
    public ResponseEntity<CatalogoProcedimentos> catalogo() {
        return ResponseEntity.ok(comissaoService.catalogo());
    }

    @GetMapping("/comissoes/dentistas/{dentistaId}/regras")
    public ResponseEntity<RegrasDentista> regras(@PathVariable String dentistaId) {
        return ResponseEntity.ok(comissaoService.regras(dentistaId));
    }

    @PutMapping("/comissoes/dentistas/{dentistaId}/regras")
    public ResponseEntity<RegrasDentista> alterarRegras(@PathVariable String dentistaId, @RequestBody(required = false) AlterarRegras pedido) {
        return ResponseEntity.ok(comissaoService.alterarRegras(dentistaId, pedido));
    }

    @GetMapping("/comissoes/procedimentos/{id}")
    public ResponseEntity<ComissaoProcedimento> procedimento(@PathVariable String id) {
        return ResponseEntity.ok(comissaoService.procedimento(id));
    }

    @PutMapping("/comissoes/procedimentos/{id}")
    public ResponseEntity<ComissaoProcedimento> alterarPercentualProcedimento(@PathVariable String id,
            @RequestBody(required = false) AlterarPercentualProcedimento pedido) {
        return ResponseEntity.ok(comissaoService.alterarPercentualProcedimento(id, pedido));
    }

    @GetMapping("/dentistas/faturamento")
    public ResponseEntity<FaturamentoPorDentista> faturamentoPorDentista(@RequestParam(value = "de", required = false) String de,
                                                                         @RequestParam(value = "ate", required = false) String ate) {
        return ResponseEntity.ok(comissaoService.faturamentoPorDentista(de, ate));
    }
}
