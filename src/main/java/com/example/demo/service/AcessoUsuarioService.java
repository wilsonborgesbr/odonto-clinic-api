package com.example.demo.service;

import com.example.demo.enums.RoleEnum;
import com.example.demo.model.User;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.repository.FuncionarioRepository;
import org.springframework.stereotype.Service;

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
