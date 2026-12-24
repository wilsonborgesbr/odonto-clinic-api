package com.example.demo.service;

import com.example.demo.enums.RoleEnum;
import com.example.demo.model.Dentista;
import com.example.demo.model.Funcionario;
import com.example.demo.model.User;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.repository.FuncionarioRepository;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Quem pode entrar: vale no login, na recuperação de senha e a cada requisição. Além da própria conta, o cadastro de
 * funcionário ou dentista vinculado ao usuário não pode estar inativo; reativar o cadastro devolve o acesso.
 * O proprietário não é barrado pelo cadastro (nem pode ser inativado na tela de usuários): a clínica ficaria sem dono.
 */
@Service
public class AcessoUsuarioService {

    private final FuncionarioRepository funcionarioRepository;
    private final DentistaRepository dentistaRepository;

    public AcessoUsuarioService(FuncionarioRepository funcionarioRepository, DentistaRepository dentistaRepository) {
        this.funcionarioRepository = funcionarioRepository;
        this.dentistaRepository = dentistaRepository;
    }

    public boolean podeEntrar(User user) {
        return user.podeEntrar() && (user.getRole() == RoleEnum.PROPRIETARIO || !cadastroInativo(user));
    }

    /**
     * A regra de {@link #podeEntrar} para os usuários de uma clínica: ids dos que têm acesso, com no máximo uma consulta a
     * cada cadastro, qualquer que seja o tamanho da lista.
     */
    public Set<String> idsQuePodemEntrar(String clinicaId, Collection<User> users) {
        Set<String> funcionarios = vinculados(users, User::getFuncionarioId);
        Set<String> funcionariosInativos = funcionarios.isEmpty() ? Set.of()
                : funcionarioRepository.findByClinicaIdAndIdInAndAtivoFalse(clinicaId, funcionarios).stream()
                        .map(Funcionario::getId).collect(Collectors.toSet());
        Set<String> dentistas = vinculados(users, User::getDentistaId);
        Set<String> dentistasInativos = dentistas.isEmpty() ? Set.of()
                : dentistaRepository.findByClinicaIdAndIdInAndAtivoFalse(clinicaId, dentistas).stream()
                        .map(Dentista::getId).collect(Collectors.toSet());
        return users.stream()
                .filter(u -> clinicaId.equals(u.getClinicaId()) && u.podeEntrar() && (u.getRole() == RoleEnum.PROPRIETARIO
                        || !contem(funcionariosInativos, u.getFuncionarioId()) && !contem(dentistasInativos, u.getDentistaId())))
                .map(User::getId)
                .collect(Collectors.toSet());
    }

    private static Set<String> vinculados(Collection<User> users, Function<User, String> campo) {
        return users.stream().map(campo).filter(AcessoUsuarioService::temVinculo).collect(Collectors.toSet());
    }

    private static boolean contem(Set<String> ids, String id) {
        return id != null && ids.contains(id);
    }

    /** Convite ainda de pé: conta pendente, não desativada e com o cadastro vinculado ativo. */
    public boolean podeAtivar(User user) {
        return user.pendenteAtivacao() && Boolean.TRUE.equals(user.getAtivo()) && !cadastroInativo(user);
    }

    private boolean cadastroInativo(User user) {
        return temVinculo(user.getFuncionarioId())
                        && funcionarioRepository.existsByIdAndClinicaIdAndAtivoFalse(user.getFuncionarioId(), user.getClinicaId())
                || temVinculo(user.getDentistaId())
                        && dentistaRepository.existsByIdAndClinicaIdAndAtivoFalse(user.getDentistaId(), user.getClinicaId());
    }

    private static boolean temVinculo(String id) {
        return id != null && !id.isBlank();
    }
}
