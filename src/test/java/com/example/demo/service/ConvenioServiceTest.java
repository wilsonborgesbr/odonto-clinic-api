package com.example.demo.service;

import com.example.demo.model.Convenio;
import com.example.demo.repository.ConvenioRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static com.example.demo.service.TenantTestSupport.TEST_CLINICA_ID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConvenioServiceTest {

    @Mock
    private ConvenioRepository convenioRepository;

    @Mock
    private DenominacaoService denominacaoService;

    @InjectMocks
    private ConvenioService convenioService;

    private Convenio convenio;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(denominacaoService.atual()).thenReturn(com.example.demo.enums.DenominacaoEnum.CLINICA);
        TenantTestSupport.loginTestUser();
        convenio = Convenio.builder()
                .id("conv-123")
                .clinicaId(TEST_CLINICA_ID)
                .nome("Bradesco Dental")
                .cnpj("11.222.333/0001-81")
                .telefone("(11) 4004-0019")
                .email("contato@bradescodental.com.br")
                .tabelaDePrecos("Tabela A")
                .ativo(true)
                .build();
    }

    @AfterEach
    void tearDown() {
        TenantTestSupport.logout();
    }

    @Test
    void criar_DeveSalvarConvenioComAtivoETimestamps() {
        when(convenioRepository.findByCnpjAndClinicaId(convenio.getCnpj(), TEST_CLINICA_ID))
                .thenReturn(Optional.empty());
        when(convenioRepository.save(any(Convenio.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Convenio resultado = convenioService.criar(convenio);

        assertNotNull(resultado);
        assertEquals(TEST_CLINICA_ID, resultado.getClinicaId());
        assertTrue(resultado.getAtivo());
        assertNotNull(resultado.getCreatedAt());
        assertNotNull(resultado.getUpdatedAt());
        verify(convenioRepository, times(1)).save(any(Convenio.class));
    }

    @Test
    void criar_IgnoraTabelaDeValoresEVigencia() {
        when(convenioRepository.findByCnpjAndClinicaId(convenio.getCnpj(), TEST_CLINICA_ID)).thenReturn(Optional.empty());
        when(convenioRepository.save(any(Convenio.class))).thenAnswer(invocation -> invocation.getArgument(0));
        convenio.setTabelaValores(new java.util.ArrayList<>(java.util.List.of(com.example.demo.model.ItemTabelaConvenio.builder()
                .nomeProcedimento(com.example.demo.enums.NomeProcedimentoEnum.PROFILAXIA).valorCentavos(1L).build())));
        convenio.setTabelaVigenteDesde(java.time.LocalDate.of(2020, 1, 1));

        Convenio resultado = convenioService.criar(convenio);

        assertTrue(resultado.getTabelaValores().isEmpty());
        assertNull(resultado.getTabelaVigenteDesde());
    }

    @Test
    void criar_ComCnpjDuplicado_DeveLancarExcecao() {
        when(convenioRepository.findByCnpjAndClinicaId(convenio.getCnpj(), TEST_CLINICA_ID))
                .thenReturn(Optional.of(convenio));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> convenioService.criar(convenio));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("CNPJ já cadastrado nesta clínica.", exception.getReason());
        verify(convenioRepository, never()).save(any(Convenio.class));
    }

    @Test
    void buscarPorId_InexistenteOuInativo_DeveLancarExcecao() {
        when(convenioRepository.findByIdAndClinicaId("invalido", TEST_CLINICA_ID))
                .thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> convenioService.buscarPorId("invalido"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        assertEquals("Convênio não encontrado.", exception.getReason());
    }

    @Test
    void atualizar_ComSucesso_DeveAtualizarCamposETimestamp() {
        Convenio dadosAtualizados = Convenio.builder()
                .nome("Bradesco Dental Premium")
                .cnpj("11.222.333/0001-81") // mesmo CNPJ
                .telefone("(11) 99999-9999")
                .email("premium@bradescodental.com.br")
                .tabelaDePrecos("Tabela Premium")
                .build();

        when(convenioRepository.findByIdAndClinicaId("conv-123", TEST_CLINICA_ID))
                .thenReturn(Optional.of(convenio));
        when(convenioRepository.save(any(Convenio.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Convenio resultado = convenioService.atualizar("conv-123", dadosAtualizados);

        assertEquals("Bradesco Dental Premium", resultado.getNome());
        assertEquals("(11) 99999-9999", resultado.getTelefone());
        assertEquals("premium@bradescodental.com.br", resultado.getEmail());
        assertEquals("Tabela Premium", resultado.getTabelaDePrecos());
        assertNotNull(resultado.getUpdatedAt());
    }

    @Test
    void atualizar_CnpjExistenteEmOutroConvenio_DeveLancarExcecao() {
        Convenio dadosAtualizados = Convenio.builder()
                .nome("Bradesco Dental Premium")
                .cnpj("11.444.777/0001-61") // novo CNPJ
                .build();

        Convenio outroConvenio = Convenio.builder()
                .id("conv-999")
                .cnpj("11.444.777/0001-61")
                .build();

        when(convenioRepository.findByIdAndClinicaId("conv-123", TEST_CLINICA_ID))
                .thenReturn(Optional.of(convenio));
        when(convenioRepository.findByCnpjAndClinicaId("11.444.777/0001-61", TEST_CLINICA_ID))
                .thenReturn(Optional.of(outroConvenio));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> convenioService.atualizar("conv-123", dadosAtualizados));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("CNPJ já cadastrado nesta clínica.", exception.getReason());
    }

    @Test
    void deletar_DeveRealizarSoftDelete() {
        when(convenioRepository.findByIdAndClinicaId("conv-123", TEST_CLINICA_ID))
                .thenReturn(Optional.of(convenio));
        when(convenioRepository.save(any(Convenio.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        convenioService.deletar("conv-123");

        assertFalse(convenio.getAtivo());
        assertNotNull(convenio.getUpdatedAt());
        verify(convenioRepository, times(1)).save(convenio);
    }
}
