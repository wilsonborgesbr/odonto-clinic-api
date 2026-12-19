package com.example.demo.controller;

import com.example.demo.dto.RelatorioDTOs.Dre;
import com.example.demo.dto.RelatorioDTOs.Faturamento;
import com.example.demo.dto.RelatorioDTOs.FluxoCaixa;
import com.example.demo.dto.RelatorioDTOs.Inadimplencia;
import com.example.demo.dto.RelatorioDTOs.OrigemPacientes;
import com.example.demo.dto.RelatorioDTOs.Procedimentos;
import com.example.demo.dto.RelatorioDTOs.ProdutividadeDentistas;
import com.example.demo.dto.RelatorioDTOs.RelatorioEstoque;
import com.example.demo.dto.RelatorioDTOs.Retencao;
import com.example.demo.service.RelatorioClinicaService;
import com.example.demo.service.RelatorioService;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Relatórios das Fases 1 e 2 (docs/contrato-modulo-relatorios.md). Permissão no SecurityConfig, plano no AssinaturaFilter. */
@RestController
@RequestMapping("/api/relatorios")
@Tag(name = "Relatórios", description = "Produtividade, faturamento, fluxo de caixa, DRE, inadimplência, procedimentos, retenção, origem de pacientes e estoque")
public class RelatorioController {

    private final RelatorioService relatorioService;
    private final RelatorioClinicaService relatorioClinicaService;

    public RelatorioController(RelatorioService relatorioService, RelatorioClinicaService relatorioClinicaService) {
        this.relatorioService = relatorioService;
        this.relatorioClinicaService = relatorioClinicaService;
    }

    @GetMapping("/produtividade/dentistas")
    public ResponseEntity<ProdutividadeDentistas> produtividadeDentistas(
            @RequestParam(value = "de", required = false) String de,
            @RequestParam(value = "ate", required = false) String ate,
            @RequestParam(value = "comparar", required = false) String comparar,
            @RequestParam(value = "compDe", required = false) String compDe,
            @RequestParam(value = "compAte", required = false) String compAte,
            @RequestParam(value = "dentistaId", required = false) String dentistaId) {
        return ResponseEntity.ok(relatorioService.produtividadeDentistas(de, ate, comparar, compDe, compAte, dentistaId));
    }

    @GetMapping("/faturamento")
    public ResponseEntity<Faturamento> faturamento(
            @RequestParam(value = "de", required = false) String de,
            @RequestParam(value = "ate", required = false) String ate,
            @RequestParam(value = "granularidade", required = false) String granularidade,
            @RequestParam(value = "formaPagamento", required = false) String formaPagamento,
            @RequestParam(value = "origem", required = false) String origem,
            @RequestParam(value = "comparar", required = false) String comparar,
            @RequestParam(value = "compDe", required = false) String compDe,
            @RequestParam(value = "compAte", required = false) String compAte) {
        return ResponseEntity.ok(relatorioService.faturamento(de, ate, granularidade, formaPagamento, origem, comparar, compDe, compAte));
    }

    @GetMapping("/fluxo-caixa")
    public ResponseEntity<FluxoCaixa> fluxoCaixa(
            @RequestParam(value = "de", required = false) String de,
            @RequestParam(value = "ate", required = false) String ate,
            @RequestParam(value = "granularidade", required = false) String granularidade,
            @RequestParam(value = "incluirPrevisto", required = false) String incluirPrevisto) {
        return ResponseEntity.ok(relatorioService.fluxoCaixa(de, ate, granularidade, incluirPrevisto));
    }

    @GetMapping("/dre")
    public ResponseEntity<Dre> dre(
            @RequestParam(value = "de", required = false) String de,
            @RequestParam(value = "ate", required = false) String ate,
            @RequestParam(value = "comparar", required = false) String comparar,
            @RequestParam(value = "compDe", required = false) String compDe,
            @RequestParam(value = "compAte", required = false) String compAte) {
        return ResponseEntity.ok(relatorioService.dre(de, ate, comparar, compDe, compAte));
    }

    @GetMapping("/inadimplencia")
    public ResponseEntity<Inadimplencia> inadimplencia(
            @RequestParam(value = "ate", required = false) String ate,
            @RequestParam(value = "faixa", required = false) String faixa,
            @RequestParam(value = "pagina", required = false) Integer pagina,
            @RequestParam(value = "tamanho", required = false) Integer tamanho) {
        return ResponseEntity.ok(relatorioService.inadimplencia(ate, faixa, pagina, tamanho));
    }

    @GetMapping("/procedimentos")
    public ResponseEntity<Procedimentos> procedimentos(
            @RequestParam(value = "de", required = false) String de,
            @RequestParam(value = "ate", required = false) String ate) {
        return ResponseEntity.ok(relatorioClinicaService.procedimentos(de, ate));
    }

    @GetMapping("/retencao")
    public ResponseEntity<Retencao> retencao(
            @RequestParam(value = "de", required = false) String de,
            @RequestParam(value = "ate", required = false) String ate,
            @RequestParam(value = "semConsultaHa", required = false) String semConsultaHa,
            @RequestParam(value = "pagina", required = false) Integer pagina,
            @RequestParam(value = "tamanho", required = false) Integer tamanho) {
        return ResponseEntity.ok(relatorioClinicaService.retencao(de, ate, semConsultaHa, pagina, tamanho));
    }

    @GetMapping("/origem-pacientes")
    public ResponseEntity<OrigemPacientes> origemPacientes(
            @RequestParam(value = "de", required = false) String de,
            @RequestParam(value = "ate", required = false) String ate) {
        return ResponseEntity.ok(relatorioClinicaService.origemPacientes(de, ate));
    }

    @GetMapping("/estoque")
    public ResponseEntity<RelatorioEstoque> estoque() {
        return ResponseEntity.ok(relatorioClinicaService.estoque());
    }
}
