package com.example.demo.asaasfinanceiro;

import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusNotaFiscalAsaasEnum;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static com.example.demo.enums.StatusNotaFiscalAsaasEnum.*;
import static org.junit.jupiter.api.Assertions.*;

/** Decisões aprovadas da NFS-e: estados, permissão padrão por cargo e planos. */
class NotaFiscalRegrasTest {

    @Test
    void statusDoAsaas() {
        assertEquals(AGENDADA, StatusNotaFiscalAsaasEnum.doAsaas("SCHEDULED"));
        assertEquals(SINCRONIZADA, StatusNotaFiscalAsaasEnum.doAsaas("SYNCHRONIZED"));
        assertEquals(AUTORIZADA, StatusNotaFiscalAsaasEnum.doAsaas("AUTHORIZED"));
        assertEquals(CANCELANDO, StatusNotaFiscalAsaasEnum.doAsaas("PROCESSING_CANCELLATION"));
        assertEquals(CANCELADA, StatusNotaFiscalAsaasEnum.doAsaas("CANCELED"));
        assertEquals(CANCELAMENTO_RECUSADO, StatusNotaFiscalAsaasEnum.doAsaas("CANCELLATION_DENIED"));
        assertEquals(ERRO, StatusNotaFiscalAsaasEnum.doAsaas("ERROR"));
        assertNull(StatusNotaFiscalAsaasEnum.doAsaas("NOVO_STATUS"));
        assertNull(StatusNotaFiscalAsaasEnum.doAsaas(null));
    }

    @Test
    void soCanceladaEComErroLiberamOutraNota() {
        assertEquals(EnumSet.of(CANCELADA, ERRO), EnumSet.copyOf(
                EnumSet.allOf(StatusNotaFiscalAsaasEnum.class).stream().filter(s -> !s.ativa()).toList()));
        assertEquals(EnumSet.of(CRIANDO, INCERTA), EnumSet.copyOf(
                EnumSet.allOf(StatusNotaFiscalAsaasEnum.class).stream().filter(StatusNotaFiscalAsaasEnum::interna).toList()));
    }

    @Test
    void emitirNotaFiscal_PadraoEmProprietarioSocioAdministradorEFinanceiro() {
        EnumSet<RoleEnum> com = EnumSet.noneOf(RoleEnum.class);
        for (RoleEnum role : RoleEnum.values()) {
            if (role.permissoesPadrao().contains(PermissaoEnum.EMITIR_NOTA_FISCAL)) com.add(role);
        }
        assertEquals(EnumSet.of(RoleEnum.PROPRIETARIO, RoleEnum.SOCIO, RoleEnum.ADMINISTRADOR, RoleEnum.FINANCEIRO), com);
    }

    @Test
    void notaFiscalSoNoProENoMaster_MesmaReguaDaContaAsaas() {
        for (PlanoEnum plano : PlanoEnum.values()) {
            assertEquals(plano.asaasFinanceiro(), plano.notaFiscal(), plano.name());
        }
        assertFalse(PlanoEnum.START.notaFiscal());
        assertTrue(PlanoEnum.PRO.notaFiscal() && PlanoEnum.MASTER.notaFiscal());
    }
    @Test
    void transicoesNuncaVoltamAtras() {
        assertTrue(CRIANDO.podeMudarPara(AUTORIZADA));
        assertTrue(INCERTA.podeMudarPara(AGENDADA));
        assertTrue(AGENDADA.podeMudarPara(SINCRONIZADA));
        assertTrue(AGENDADA.podeMudarPara(AUTORIZADA));
        assertTrue(SINCRONIZADA.podeMudarPara(AUTORIZADA));
        assertTrue(SINCRONIZADA.podeMudarPara(ERRO));
        assertTrue(AUTORIZADA.podeMudarPara(CANCELANDO));
        assertTrue(AUTORIZADA.podeMudarPara(CANCELADA));
        assertTrue(CANCELANDO.podeMudarPara(CANCELAMENTO_RECUSADO));
        assertTrue(CANCELAMENTO_RECUSADO.podeMudarPara(CANCELANDO));
        assertTrue(ERRO.podeMudarPara(AUTORIZADA), "nota corrigida e reemitida no painel do Asaas");

        assertFalse(AUTORIZADA.podeMudarPara(AGENDADA));
        assertFalse(AUTORIZADA.podeMudarPara(SINCRONIZADA));
        assertFalse(AUTORIZADA.podeMudarPara(ERRO));
        assertFalse(SINCRONIZADA.podeMudarPara(AGENDADA));
        assertFalse(CANCELANDO.podeMudarPara(AUTORIZADA));
        assertFalse(CANCELAMENTO_RECUSADO.podeMudarPara(AUTORIZADA));
        assertFalse(AGENDADA.podeMudarPara(CRIANDO));
        assertFalse(ERRO.podeMudarPara(AGENDADA));
        assertFalse(ERRO.podeMudarPara(CANCELANDO));
        assertFalse(AUTORIZADA.podeMudarPara(null));
        assertFalse(AUTORIZADA.podeMudarPara(AUTORIZADA));
        for (StatusNotaFiscalAsaasEnum s : StatusNotaFiscalAsaasEnum.values()) {
            assertFalse(CANCELADA.podeMudarPara(s), "cancelada é final");
        }
    }

    @Test
    void webhookAssinaOsOitoEventosDeNotaFiscal() {
        List<String> notas = ConexaoAsaasFinanceiroService.EVENTOS_WEBHOOK.stream().filter(e -> e.startsWith("INVOICE_")).toList();
        assertEquals(List.of("INVOICE_CREATED", "INVOICE_UPDATED", "INVOICE_SYNCHRONIZED", "INVOICE_AUTHORIZED",
                "INVOICE_PROCESSING_CANCELLATION", "INVOICE_CANCELED", "INVOICE_CANCELLATION_DENIED", "INVOICE_ERROR"), notas);
        assertEquals(20, ConexaoAsaasFinanceiroService.EVENTOS_WEBHOOK.size());
    }

    @Test
    void enderecoCompletoDoTomador() {
        com.example.demo.model.Paciente p = com.example.demo.model.Paciente.builder()
                .endereco(com.example.demo.model.Endereco.builder().cep("01310100").logradouro("Rua A").numero("1")
                        .bairro("Centro").cidade("São Paulo").estado("SP").build()).build();
        ClienteAsaasPaciente.exigirEnderecoCompleto(p);
        p.getEndereco().setCep("0131010");
        org.springframework.web.server.ResponseStatusException e = assertThrows(
                org.springframework.web.server.ResponseStatusException.class, () -> ClienteAsaasPaciente.exigirEnderecoCompleto(p));
        assertEquals("O endereço do paciente está incompleto (falta CEP). Corrija o cadastro do paciente para emitir a nota fiscal.",
                e.getReason());
    }
}
