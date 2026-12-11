package com.example.demo.service;

import com.example.demo.enums.CategoriaContaPagarEnum;
import com.example.demo.enums.StatusFinanceiroEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.model.ContaPagar;
import com.example.demo.repository.ContaPagarRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Optional;

import static com.example.demo.service.TenantTestSupport.TEST_CLINICA_ID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContaPagarServiceTest {

    @Mock
    private ContaPagarRepository contaPagarRepository;

    @Mock
    private VersaoFinanceiroService versoes;

    @InjectMocks
    private ContaPagarService contaPagarService;

    private ContaPagar contaPagarPendente;

    @BeforeEach
    void setUp() {
        TenantTestSupport.loginTestUser();
        contaPagarPendente = ContaPagar.builder()
                .id("despesa-123")
                .clinicaId(TEST_CLINICA_ID)
                .descricao("Compra de luvas e máscaras")
                .categoria(CategoriaContaPagarEnum.MATERIAL_ODONTOLOGICO)
                .fornecedor("Dental Cremer")
                .valor(350.0)
                .dataVencimento(LocalDate.now().plusDays(5))
                .status(StatusFinanceiroEnum.PENDENTE)
                .build();
    }

    @AfterEach
    void tearDown() {
        TenantTestSupport.logout();
    }

    @Test
    void criar_DeveDefinirDatasEStatusPadrao() {
        when(contaPagarRepository.save(any(ContaPagar.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ContaPagar resultado = contaPagarService.criar(contaPagarPendente);

        assertNotNull(resultado);
        assertEquals(TEST_CLINICA_ID, resultado.getClinicaId());
        assertNotNull(resultado.getCreatedAt());
        assertNotNull(resultado.getUpdatedAt());
        assertEquals(StatusFinanceiroEnum.PENDENTE, resultado.getStatus());
        verify(contaPagarRepository, times(1)).save(any(ContaPagar.class));
    }

    @Test
    void criar_ComStatusPagoEDataNula_DeveDefinirDataPagamentoComoHoje() {
        contaPagarPendente.setStatus(StatusFinanceiroEnum.PAGO);
        when(contaPagarRepository.save(any(ContaPagar.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ContaPagar resultado = contaPagarService.criar(contaPagarPendente);

        assertEquals(StatusFinanceiroEnum.PAGO, resultado.getStatus());
        assertEquals(com.example.demo.util.FusoBrasil.hoje(), resultado.getDataPagamento());
    }

    @Test
    void buscarPorId_Inexistente_DeveLancarExcecao() {
        when(contaPagarRepository.findByIdAndClinicaId("invalido", TEST_CLINICA_ID))
                .thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> contaPagarService.buscarPorId("invalido"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        assertEquals("Conta a pagar não encontrada.", exception.getReason());
    }

    @Test
    void atualizar_ParaPago_DeveDefinirDataPagamento() {
        ContaPagar dadosAtualizacao = ContaPagar.builder()
                .descricao("Novo Nome")
                .categoria(CategoriaContaPagarEnum.LUZ)
                .status(StatusFinanceiroEnum.PAGO)
                .valor(350.0)
                .build();

        when(contaPagarRepository.findByIdAndClinicaId("despesa-123", TEST_CLINICA_ID))
                .thenReturn(Optional.of(contaPagarPendente));
        when(contaPagarRepository.save(any(ContaPagar.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ContaPagar resultado = contaPagarService.atualizar("despesa-123", dadosAtualizacao);

        assertEquals("Novo Nome", resultado.getDescricao());
        assertEquals(CategoriaContaPagarEnum.LUZ, resultado.getCategoria());
        assertEquals(StatusFinanceiroEnum.PAGO, resultado.getStatus());
        assertEquals(com.example.demo.util.FusoBrasil.hoje(), resultado.getDataPagamento());
    }

    @Test
    void criar_Parcelado_CemEmTres_UltimaParcelaAbsorveOCentavoQueFalta() {
        assertArrayEquals(new double[]{33.33, 33.33, 33.34}, valoresDasParcelasPagar(100.0, 3));
    }

    @Test
    void criar_Parcelado_DuzentosEmTres_UltimaParcelaDescontaOCentavoQueSobra() {
        assertArrayEquals(new double[]{66.67, 66.67, 66.66}, valoresDasParcelasPagar(200.0, 3));
    }

    private double[] valoresDasParcelasPagar(double total, int parcelas) {
        when(contaPagarRepository.save(any(ContaPagar.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        contaPagarPendente.setTipoPagamento(TipoPagamentoProcedimentoEnum.PARCELADO);
        contaPagarPendente.setNumeroParcelas(parcelas);
        contaPagarPendente.setValor(total);

        contaPagarService.criar(contaPagarPendente);

        ArgumentCaptor<ContaPagar> salvas = ArgumentCaptor.forClass(ContaPagar.class);
        verify(contaPagarRepository, times(parcelas)).save(salvas.capture());
        for (int i = 0; i < parcelas; i++) {
            assertEquals(i + 1, salvas.getAllValues().get(i).getParcelaAtual());
        }
        return salvas.getAllValues().stream().mapToDouble(ContaPagar::getValor).toArray();
    }
}
