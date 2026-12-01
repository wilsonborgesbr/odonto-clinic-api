package com.example.demo.service;

import com.example.demo.dto.VinculoDisponivelDTO;
import com.example.demo.model.Dentista;
import com.example.demo.model.Funcionario;
import com.example.demo.model.User;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.repository.FuncionarioRepository;
import com.example.demo.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Vínculo do usuário com o cadastro de funcionário ou dentista da clínica: um cadastro tem no máximo um usuário. */
@Service
public class VinculoUsuarioService {

    private final FuncionarioRepository funcionarioRepository;
    private final DentistaRepository dentistaRepository;
    private final UserRepository userRepository;

    public VinculoUsuarioService(FuncionarioRepository funcionarioRepository, DentistaRepository dentistaRepository,
                                 UserRepository userRepository) {
        this.funcionarioRepository = funcionarioRepository;
        this.dentistaRepository = dentistaRepository;
        this.userRepository = userRepository;
    }

    /** Cadastros ativos sem usuário (usuário inativo também ocupa o vínculo: ele pode ser reativado). */
    public List<VinculoDisponivelDTO> disponiveis(String clinicaId) {
        List<User> usuarios = userRepository.findByClinicaId(clinicaId);
        Set<String> funcionariosOcupados = ocupados(usuarios, User::getFuncionarioId);
        Set<String> dentistasOcupados = ocupados(usuarios, User::getDentistaId);

        List<VinculoDisponivelDTO> lista = new ArrayList<>();
        for (Funcionario f : funcionarioRepository.findByClinicaIdAndAtivoTrue(clinicaId)) {
            if (!funcionariosOcupados.contains(f.getId())) {
                lista.add(new VinculoDisponivelDTO(f.getId(), f.getNomeCompleto(), "FUNCIONARIO"));
            }
        }
        for (Dentista d : dentistaRepository.findByClinicaIdAndAtivoTrue(clinicaId)) {
            if (!dentistasOcupados.contains(d.getId())) {
                lista.add(new VinculoDisponivelDTO(d.getId(), d.getNomeCompleto(), "DENTISTA"));
            }
        }
        Collator ptBr = Collator.getInstance(Locale.forLanguageTag("pt-BR"));
        lista.sort(Comparator.comparing(v -> Objects.toString(v.nome(), ""), ptBr));
        return lista;
    }

    /** {@code userId} nulo na criação. */
    public void conferirFuncionario(String id, String userId, String clinicaId) {
        boolean existe = funcionarioRepository.findByIdAndClinicaId(id, clinicaId)
                .filter(f -> Boolean.TRUE.equals(f.getAtivo())).isPresent();
        conferir(existe, id, userId, clinicaId, User::getFuncionarioId, "Funcionário");
    }

    public void conferirDentista(String id, String userId, String clinicaId) {
        boolean existe = dentistaRepository.findByIdAndClinicaId(id, clinicaId)
                .filter(d -> Boolean.TRUE.equals(d.getAtivo())).isPresent();
        conferir(existe, id, userId, clinicaId, User::getDentistaId, "Dentista");
    }

    private void conferir(boolean existe, String id, String userId, String clinicaId,
                          Function<User, String> vinculo, String rotulo) {
        if (!existe) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, rotulo + " não encontrado ou inativo.");
        }
        boolean ocupado = userRepository.findByClinicaId(clinicaId).stream()
                .anyMatch(u -> id.equals(vinculo.apply(u)) && !u.getId().equals(userId));
        if (ocupado) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, rotulo + " já vinculado a outro usuário.");
        }
    }

    private static Set<String> ocupados(List<User> usuarios, Function<User, String> vinculo) {
        return usuarios.stream().map(vinculo).filter(Objects::nonNull).collect(Collectors.toSet());
    }
}
