package com.example.demo.model;

import com.example.demo.enums.CicloAssinaturaEnum;
import com.example.demo.enums.PlanoEnum;
import com.example.demo.enums.StatusAssinaturaEnum;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static com.example.demo.enums.StatusAssinaturaEnum.*;
import static org.junit.jupiter.api.Assertions.*;

/** Tabela 3.3: status efetivo por data, e os preços e limites da seção 2. */
class AssinaturaStatusTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 2);

    private static StatusAssinaturaEnum efetivo(Assinatura a, LocalDate hoje) {
        return a.statusEfetivo(hoje);
    }

    @Test
    void testeGratisAteOUltimoDiaInclusive() {
        Assinatura a = Assinatura.builder().status(TRIAL).trialInicio(D).trialFim(D.plusDays(7)).build();
        assertEquals(TRIAL, efetivo(a, D));
        assertEquals(TRIAL, efetivo(a, D.plusDays(7)));
        assertEquals(TRIAL_EXPIRADO, efetivo(a, D.plusDays(8)));
        assertTrue(a.bloqueiaAcesso(D.plusDays(8)));
        assertFalse(a.bloqueiaAcesso(D.plusDays(7)));
    }

    @Test
    void carenciaDeCincoDiasDepoisDoVencimento() {
        Assinatura a = Assinatura.builder().status(INADIMPLENTE).atrasadoDesde(D).build();
        assertEquals(INADIMPLENTE, efetivo(a, D.plusDays(5)));
        assertFalse(a.bloqueiaAcesso(D.plusDays(5)));
        assertEquals(SUSPENSA, efetivo(a, D.plusDays(6)));
        assertTrue(a.bloqueiaAcesso(D.plusDays(6)));
    }

    @Test
    void cancelamentoAgendadoAteOFimDoPeriodoPago() {
        Assinatura a = Assinatura.builder().status(CANCELAMENTO_AGENDADO).acessoPagoAte(D).build();
        assertEquals(CANCELAMENTO_AGENDADO, efetivo(a, D));
        assertEquals(CANCELADA, efetivo(a, D.plusDays(1)));
        assertEquals(CANCELADA, efetivo(Assinatura.builder().status(CANCELAMENTO_AGENDADO).build(), D));
    }

    @Test
    void estadosSemCondicaoDeData() {
        for (StatusAssinaturaEnum s : new StatusAssinaturaEnum[]{CORTESIA, ATIVA, SUSPENSA, CANCELADA, TRIAL_EXPIRADO}) {
            assertEquals(s, efetivo(Assinatura.builder().status(s).build(), D.plusYears(5)));
        }
        assertEquals(CORTESIA, efetivo(Assinatura.builder().build(), D));
        assertEquals(CORTESIA, efetivo(Assinatura.cortesia("c1"), D.plusYears(10)));
    }

    @Test
    void soTesteExpiradoSuspensaECanceladaBloqueiam() {
        for (StatusAssinaturaEnum s : StatusAssinaturaEnum.values()) {
            assertEquals(s == TRIAL_EXPIRADO || s == SUSPENSA || s == CANCELADA, s.bloqueiaAcesso(), s.name());
        }
    }

    @Test
    void precosELimitesDoCatalogo() {
        assertPreco(PlanoEnum.START, "69.90", "718.80", "59.90", "120.00");
        assertPreco(PlanoEnum.PRO, "119.90", "1198.80", "99.90", "240.00");
        assertPreco(PlanoEnum.MASTER, "199.90", "2038.80", "169.90", "360.00");
        assertEquals(1, PlanoEnum.START.limiteDentistas());
        assertEquals(2, PlanoEnum.START.limiteUsuarios());
        assertEquals(3, PlanoEnum.PRO.limiteDentistas());
        assertEquals(5, PlanoEnum.PRO.limiteUsuarios());
        assertNull(PlanoEnum.MASTER.limiteDentistas());
        assertNull(PlanoEnum.MASTER.limiteUsuarios());
        assertFalse(PlanoEnum.START.estoque() || PlanoEnum.START.googleAgenda());
        assertTrue(PlanoEnum.PRO.estoque() && PlanoEnum.PRO.googleAgenda());
        assertFalse(PlanoEnum.START.relatoriosAvancados());
        assertTrue(PlanoEnum.PRO.relatoriosAvancados() && PlanoEnum.MASTER.relatoriosAvancados());
    }

    @Test
    void fimDoCicloMensalEAnual() {
        assertEquals(LocalDate.of(2027, 1, 2), CicloAssinaturaEnum.MENSAL.fimDoCiclo(D));
        assertEquals(LocalDate.of(2027, 2, 28), CicloAssinaturaEnum.MENSAL.fimDoCiclo(LocalDate.of(2027, 1, 31)));
        assertEquals(LocalDate.of(2027, 12, 2), CicloAssinaturaEnum.ANUAL.fimDoCiclo(D));
        assertEquals("MONTHLY", CicloAssinaturaEnum.MENSAL.cicloAsaas());
        assertEquals("YEARLY", CicloAssinaturaEnum.ANUAL.cicloAsaas());
    }

    private static void assertPreco(PlanoEnum p, String mensal, String anual, String equivalente, String economia) {
        assertEquals(0, new BigDecimal(mensal).compareTo(p.valor(CicloAssinaturaEnum.MENSAL)), p.name());
        assertEquals(0, new BigDecimal(anual).compareTo(p.valor(CicloAssinaturaEnum.ANUAL)), p.name());
        assertEquals(0, new BigDecimal(equivalente).compareTo(p.equivalenteMensalNoAnual()), p.name());
        assertEquals(0, new BigDecimal(economia).compareTo(p.economiaAnual()), p.name());
    }
}
