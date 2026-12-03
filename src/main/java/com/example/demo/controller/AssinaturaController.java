package com.example.demo.controller;

import com.example.demo.dto.AssinaturaDTOs.AssinarRequest;
import com.example.demo.dto.AssinaturaDTOs.CheckoutResponse;
import com.example.demo.dto.AssinaturaDTOs.DadosPagamentoResponse;
import com.example.demo.dto.AssinaturaDTOs.FaturaResponse;
import com.example.demo.dto.AssinaturaDTOs.PlanoResponse;
import com.example.demo.dto.AssinaturaDTOs.ResumoResponse;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.service.AssinaturaService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Liberado mesmo com a clínica bloqueada por cobrança: é por aqui que o dono regulariza. */
@RestController
@RequestMapping("/api/assinatura")
@Tag(name = "Assinatura", description = "Plano do Bokka, teste grátis, faturas e cancelamento (Asaas)")
public class AssinaturaController {

    @Autowired
    private AssinaturaService assinaturaService;

    @GetMapping
    public ResponseEntity<ResumoResponse> resumo() {
        return ResponseEntity.ok(assinaturaService.resumo(AuthContextHelper.currentUser()));
    }

    @GetMapping("/planos")
    public ResponseEntity<List<PlanoResponse>> planos() {
        return ResponseEntity.ok(assinaturaService.planos());
    }

    @GetMapping("/faturas")
    public ResponseEntity<Page<FaturaResponse>> faturas(Pageable pageable) {
        return ResponseEntity.ok(assinaturaService.faturas(AuthContextHelper.currentUser(), pageable));
    }

    /** Pix e boleto da fatura em aberto para pagar sem sair do Bokka; cartão segue pelo {@code invoiceUrl}. */
    @GetMapping("/faturas/{id}/pagamento")
    public ResponseEntity<DadosPagamentoResponse> dadosParaPagar(@PathVariable String id) {
        return ResponseEntity.ok(assinaturaService.dadosParaPagar(AuthContextHelper.currentUser(), id));
    }

    /** 201 com a fatura nova; 200 com a mesma fatura quando o pedido repete um checkout aberto hoje (clique duplo). */
    @PostMapping("/assinar")
    public ResponseEntity<CheckoutResponse> assinar(@RequestBody @Valid AssinarRequest pedido) {
        AssinaturaService.Checkout checkout = assinaturaService.assinar(AuthContextHelper.currentUser(), pedido);
        return ResponseEntity.status(checkout.novo() ? HttpStatus.CREATED : HttpStatus.OK).body(checkout.resposta());
    }

    @PostMapping("/cancelar")
    public ResponseEntity<ResumoResponse> cancelar() {
        return ResponseEntity.ok(assinaturaService.cancelar(AuthContextHelper.currentUser()));
    }
}
