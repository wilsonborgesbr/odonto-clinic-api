package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.ConfiguracaoFiscalAsaasService.Aptidao;
import com.example.demo.enums.AmbienteAsaasEnum;
import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.repository.AsaasConfiguracaoFiscalRepository;
import com.example.demo.service.DenominacaoService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** A consulta de aptidão entra no cache antes de ler o banco: qualquer falha precisa concluí-la. */
class AptidaoFiscalTest {

    @Test
    void falhaAoLerOTermo_ConcluiAConsultaEAsProximasRespondem() {
        DenominacaoService denominacoes = mock(DenominacaoService.class);
        when(denominacoes.daClinica("c1"))
                .thenThrow(new DataAccessResourceFailureException("banco fora"))
                .thenReturn(DenominacaoEnum.CONSULTORIO);
        ConexaoAsaasFinanceiroService conexoes = mock(ConexaoAsaasFinanceiroService.class);
        when(conexoes.conexaoAtiva("c1")).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
                ConexaoAsaasFinanceiroService.msgSemConexao(DenominacaoEnum.CONSULTORIO)));
        ConfiguracaoFiscalAsaasService service = new ConfiguracaoFiscalAsaasService(mock(AsaasConfiguracaoFiscalRepository.class),
                conexoes, mock(AsaasClinicaClient.class), new AsaasFinanceiroProperties(AmbienteAsaasEnum.PRODUCAO, "https://x", 2000),
                Runnable::run, denominacoes);

        Aptidao primeira = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> service.aptidao("c1"));
        assertNull(primeira.apta());
        assertEquals(ConfiguracaoFiscalAsaasService.avisoEmissaoSemResposta(DenominacaoEnum.CLINICA), primeira.aviso(),
                "sem o termo, usa clínica sem nova ida ao banco");
        verify(denominacoes, times(1)).daClinica("c1");

        Aptidao segunda = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> service.aptidao("c1"));
        assertEquals(primeira.aviso(), segunda.aviso(), "a próxima consulta responde, sem esperar a primeira para sempre");

        service.invalidarAptidao("c1");
        Aptidao terceira = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> service.aptidao("c1"));
        assertEquals(Boolean.FALSE, terceira.apta());
        assertEquals(ConfiguracaoFiscalAsaasService.avisoEmissaoIndisponivel(DenominacaoEnum.CONSULTORIO), terceira.aviso(),
                "com o banco de volta, o termo vem da clínica");
    }
}
