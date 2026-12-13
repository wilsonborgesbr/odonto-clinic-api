package com.example.demo.controller;

import com.example.demo.asaasfinanceiro.ConexaoAsaasFinanceiroService;
import com.example.demo.asaasfinanceiro.ConfiguracaoFiscalAsaasService;
import com.example.demo.asaasfinanceiro.SaldoAsaasService;
import com.example.demo.dto.SaldoAsaasResponse;
import com.example.demo.model.User;
import com.example.demo.dto.AsaasFinanceiroDTOs.ConectarRequest;
import com.example.demo.dto.AsaasFinanceiroDTOs.StatusResponse;
import com.example.demo.security.AuthContextHelper;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Conexão da conta Asaas da própria clínica (cobrança de pacientes). Só proprietário e sócio; conectar exige plano
 * Pro ou Master (trava no {@code AssinaturaFilter}). A chave nunca volta: só os 4 últimos caracteres.
 */
@RestController
@RequestMapping("/api/financeiro/asaas")
public class AsaasFinanceiroController {

    private final ConexaoAsaasFinanceiroService conexaoService;
    private final SaldoAsaasService saldoService;
    private final ConfiguracaoFiscalAsaasService configuracaoFiscal;

    public AsaasFinanceiroController(ConexaoAsaasFinanceiroService conexaoService, SaldoAsaasService saldoService,
                                     ConfiguracaoFiscalAsaasService configuracaoFiscal) {
        this.conexaoService = conexaoService;
        this.saldoService = saldoService;
        this.configuracaoFiscal = configuracaoFiscal;
    }

    /** Saldo da conta Asaas da clínica. Nunca dá erro por causa do Asaas: {@code disponivel: false} com o motivo. */
    @GetMapping("/saldo")
    public ResponseEntity<SaldoAsaasResponse> saldo() {
        return ResponseEntity.ok(saldoService.saldo(AuthContextHelper.currentUser()));
    }

    @GetMapping("/status")
    public ResponseEntity<StatusResponse> status() {
        return ResponseEntity.ok(conexaoService.status(AuthContextHelper.currentUser()));
    }

    /** Conectar ou desconectar muda o saldo e a aptidão fiscal que a tela deve ver: o guardado é descartado. */
    @PostMapping("/conectar")
    public ResponseEntity<StatusResponse> conectar(@RequestBody @Valid ConectarRequest pedido) {
        User user = AuthContextHelper.currentUser();
        try {
            return ResponseEntity.ok(conexaoService.conectar(user, pedido.apiKey()));
        } finally {
            saldoService.invalidar(user.getClinicaId());
            configuracaoFiscal.invalidarAptidao(user.getClinicaId());
        }
    }

    @PostMapping("/desconectar")
    public ResponseEntity<StatusResponse> desconectar() {
        User user = AuthContextHelper.currentUser();
        try {
            return ResponseEntity.ok(conexaoService.desconectar(user));
        } finally {
            saldoService.invalidar(user.getClinicaId());
            configuracaoFiscal.invalidarAptidao(user.getClinicaId());
        }
    }
}
