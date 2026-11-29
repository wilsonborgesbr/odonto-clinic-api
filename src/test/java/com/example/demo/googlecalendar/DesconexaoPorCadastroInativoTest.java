package com.example.demo.googlecalendar;

import com.example.demo.model.User;
import com.example.demo.repository.GoogleCalendarConexaoRepository;
import com.example.demo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.*;

/** A inativação do cadastro não pode falhar por causa do Google, e a falha de um usuário não poupa os demais. */
@ExtendWith(MockitoExtension.class)
class DesconexaoPorCadastroInativoTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private GoogleCalendarConexaoRepository conexaoRepository;

    @InjectMocks
    private ConexaoGoogleService service;

    private static User user(String id) {
        return User.builder().id(id).clinicaId("c1").build();
    }

    @Test
    void falhaEmUmUsuario_NaoLancaEDesconectaOsDemais() {
        when(userRepository.findByClinicaIdAndDentistaId("c1", "d1")).thenReturn(List.of(user("u1"), user("u2")));
        when(conexaoRepository.findByClinicaIdAndUserId("c1", "u1")).thenThrow(new RuntimeException("mongo fora"));
        when(conexaoRepository.findByClinicaIdAndUserId("c1", "u2")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.desconectarDoDentista("c1", "d1"));

        verify(conexaoRepository).findByClinicaIdAndUserId("c1", "u2");
    }

    @Test
    void falhaAoBuscarOsVinculados_NaoLanca() {
        when(userRepository.findByClinicaIdAndFuncionarioId("c1", "f1")).thenThrow(new RuntimeException("mongo fora"));

        assertDoesNotThrow(() -> service.desconectarDoFuncionario("c1", "f1"));

        verifyNoInteractions(conexaoRepository);
    }
}
