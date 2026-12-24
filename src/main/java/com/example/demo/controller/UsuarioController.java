package com.example.demo.controller;

import com.example.demo.dto.AtualizarPreferenciasDTO;
import com.example.demo.dto.AtualizarUsuarioDTO;
import com.example.demo.dto.CriarUsuarioDTO;
import com.example.demo.dto.MensagemDTO;
import com.example.demo.dto.UsuarioDTO;
import com.example.demo.dto.VinculoDisponivelDTO;
import com.example.demo.enums.EscopoGoogleCalendarEnum;
import com.example.demo.enums.PermissaoEnum;
import com.example.demo.enums.RoleEnum;
import com.example.demo.enums.StatusContaEnum;
import com.example.demo.googlecalendar.ConexaoGoogleService;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.service.DenominacaoService;
import com.example.demo.service.ConviteUsuarioService;
import com.example.demo.service.PlanoLimiteService;
import com.example.demo.service.UserLookupService;
import com.example.demo.service.VinculoUsuarioService;
import com.example.demo.util.FormatadorTexto;
import com.example.demo.exception.CampoInvalidoException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Gestão dos usuários (logins) da clínica. Só usuários com permissão
 * {@code USUARIOS_E_PERMISSOES} podem operar — na prática, PROPRIETARIO
 * e SOCIO (e ADMINISTRADOR se explicitamente delegado).
 */
@RestController
@RequestMapping("/api/usuarios")
@Tag(name = "Usuários", description = "CRUD de usuários da clínica + RBAC")
public class UsuarioController {

    @Autowired
    private DenominacaoService denominacaoService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserLookupService userLookupService;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private ConexaoGoogleService conexaoGoogleService;

    @Autowired
    private ConviteUsuarioService conviteUsuarioService;

    @Autowired
    private VinculoUsuarioService vinculoUsuarioService;

    @Autowired
    private PlanoLimiteService planoLimiteService;

    /**
     * Só proprietário ou sócio concede a integração com o Google Calendar. Vale também para o que chega por
     * cargo: virar SOCIO traz todas as permissões, inclusive esta.
     */
    private void exigirDonoParaConceder(User ator, Set<PermissaoEnum> antes, Set<PermissaoEnum> depois) {
        boolean concedida = depois.contains(PermissaoEnum.INTEGRACAO_GOOGLE_CALENDAR)
                && !antes.contains(PermissaoEnum.INTEGRACAO_GOOGLE_CALENDAR);
        if (concedida && !ehDono(ator)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Somente o proprietário ou sócio pode conceder a integração com o Google Agenda.");
        }
    }

    private static boolean ehDono(User ator) {
        return ator.temAcessoTotal();
    }

    /** Editar, rebaixar, inativar e reativar: trocar e-mail ou senha de um sócio daria o acesso total dele. */
    private void exigirDonoParaAlterarSocio(User ator, User alvo) {
        if (alvo.getRole() == RoleEnum.SOCIO && !ehDono(ator)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Somente o proprietário ou sócio pode alterar um sócio.");
        }
    }

    /** {@code cargoAtual} nulo na criação. */
    private void exigirDonoParaPromoverASocio(User ator, RoleEnum cargoAtual, RoleEnum novo) {
        if (novo == RoleEnum.SOCIO && cargoAtual != RoleEnum.SOCIO && !ehDono(ator)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Somente o proprietário ou sócio pode atribuir o cargo de sócio.");
        }
    }

    private void exigirDonoParaMudarEscopo(User ator, EscopoGoogleCalendarEnum atual, EscopoGoogleCalendarEnum novo) {
        if (novo != null && novo != atual && !ehDono(ator)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Somente o proprietário ou sócio pode definir quais consultas vão para o Google Agenda de um usuário.");
        }
    }

    private void requireGestaoUsuarios() {
        var atual = AuthContextHelper.currentUser();
        if (!atual.permissoesEfetivas().contains(com.example.demo.enums.PermissaoEnum.USUARIOS_E_PERMISSOES)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Sem permissão para gerenciar usuários.");
        }
    }

    @Autowired
    private com.example.demo.service.AcessoUsuarioService acessoUsuarioService;

    @Autowired
    private com.example.demo.service.FotoUsuarioService fotoUsuarioService;

    private UsuarioDTO dto(User user) {
        return UsuarioDTO.from(user, acessoUsuarioService.podeEntrar(user));
    }

    @GetMapping
    public ResponseEntity<List<UsuarioDTO>> listar() {
        requireGestaoUsuarios();
        String clinicaId = AuthContextHelper.currentClinicaId();
        List<User> usuarios = userRepository.findByClinicaId(clinicaId);
        Set<String> comAcesso = acessoUsuarioService.idsQuePodemEntrar(clinicaId, usuarios);
        List<UsuarioDTO> lista = usuarios.stream()
                .map(u -> UsuarioDTO.from(u, comAcesso.contains(u.getId())))
                .toList();
        return ResponseEntity.ok(lista);
    }

    /** Cadastros que ainda podem ser vinculados a um usuário; só id, nome e tipo. */
    @GetMapping("/vinculos")
    public ResponseEntity<List<VinculoDisponivelDTO>> vinculosDisponiveis() {
        requireGestaoUsuarios();
        return ResponseEntity.ok(vinculoUsuarioService.disponiveis(AuthContextHelper.currentClinicaId()));
    }

    @GetMapping("/me")
    public ResponseEntity<UsuarioDTO> me() {
        // Endpoint aberto a qualquer usuário logado — usado pelo frontend
        // para reconciliar suas permissões após ações que alterem o próprio user.
        return ResponseEntity.ok(dto(AuthContextHelper.currentUser()));
    }

    /** O logado troca a própria senha (docs/contrato-perfil-clinica.md). */
    @PutMapping("/me/senha")
    public ResponseEntity<com.example.demo.dto.ClinicaDTOs.SenhaAlterada> alterarSenha(@RequestBody(required = false) com.example.demo.dto.ClinicaDTOs.AlterarSenha dto) {
        return ResponseEntity.ok(recuperacaoSenhaService.alterarDoLogado(dto));
    }

    @Autowired
    private com.example.demo.service.RecuperacaoSenhaService recuperacaoSenhaService;

    @Autowired
    private com.example.demo.service.ContaService contaService;

    @PatchMapping("/me/preferences")
    public ResponseEntity<UsuarioDTO> atualizarPreferencias(@RequestBody @Valid AtualizarPreferenciasDTO dto) {
        if (dto.vazio()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe ao menos uma preferência: hideFinancialInfo ou theme.");
        }

        String userId = AuthContextHelper.currentUserId();
        String clinicaId = AuthContextHelper.currentClinicaId();

        // $set por campo e atômico: PATCHs simultâneos de campos diferentes não se sobrescrevem.
        Update update = new Update().set("updatedAt", LocalDateTime.now());
        if (dto.getHideFinancialInfo() != null) {
            update.set("preferences.hideFinancialInfo", dto.getHideFinancialInfo());
        }
        if (dto.getTheme() != null) {
            update.set("preferences.theme", dto.getTheme());
        }

        Query ativoDaClinica = Query.query(Criteria.where("id").is(userId)
                .and("clinicaId").is(clinicaId)
                .and("ativo").ne(false));
        User atualizado = mongoTemplate.findAndModify(ativoDaClinica, update,
                FindAndModifyOptions.options().returnNew(true), User.class);
        if (atualizado != null) {
            return ResponseEntity.ok(dto(atualizado));
        }

        User existente = userRepository.findById(userId)
                .filter(u -> clinicaId.equals(u.getClinicaId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuário não encontrado."));
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                Boolean.TRUE.equals(existente.getAtivo()) ? "Não foi possível atualizar as preferências." : "Usuário inativo.");
    }

    /** A conta nasce pendente, sem senha: o convidado define a dele pelo link do e-mail. */
    @PostMapping
    public ResponseEntity<UsuarioDTO> criar(@RequestBody @Valid CriarUsuarioDTO dto, HttpServletRequest request) {
        requireGestaoUsuarios();
        String clinicaId = AuthContextHelper.currentClinicaId();

        String email = FormatadorTexto.email(dto.getEmail());
        if (userLookupService.emailEmUso(email, clinicaId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "E-mail já cadastrado " + denominacaoService.atual().nesta() + ".");
        }
        if (dto.getRole() == RoleEnum.PROPRIETARIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Não é possível criar outro proprietário. Use SOCIO para dar controle equivalente.");
        }

        User ator = AuthContextHelper.currentUser();
        exigirDonoParaPromoverASocio(ator, null, dto.getRole());
        exigirDonoParaMudarEscopo(ator, EscopoGoogleCalendarEnum.SOMENTE_PROPRIO, dto.getEscopoGoogleCalendar());

        String funcionarioId = vazioParaNulo(dto.getFuncionarioId());
        String dentistaId = vazioParaNulo(dto.getDentistaId());
        if (funcionarioId != null) {
            vinculoUsuarioService.conferirFuncionario(funcionarioId, null, clinicaId);
        }
        if (dentistaId != null) {
            vinculoUsuarioService.conferirDentista(dentistaId, null, clinicaId);
        }

        User novo = User.builder()
                .name(dto.getName())
                .email(email)
                .clinicaId(clinicaId)
                .role(dto.getRole())
                .permissoes(dto.getPermissoes())
                .escopoGoogleCalendar(dto.getEscopoGoogleCalendar())
                .funcionarioId(funcionarioId)
                .dentistaId(dentistaId)
                .ativo(true)
                .emailConfirmado(false)
                .statusConta(StatusContaEnum.PENDENTE_ATIVACAO)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        exigirDonoParaConceder(ator, EnumSet.noneOf(PermissaoEnum.class), novo.permissoesEfetivas());
        planoLimiteService.exigirVagaUsuario(clinicaId);

        conviteUsuarioService.registrarEnvio(clinicaId, null);
        User salvo = salvar(novo);
        conviteUsuarioService.enviar(salvo, ator, request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto(salvo));
    }

    static final String MSG_SENHA_DE_TERCEIRO =
            "A senha só pode ser alterada pelo próprio usuário, em Meu perfil ou em Esqueci minha senha.";
    static final String MSG_EMAIL_DE_TERCEIRO = "O e-mail só pode ser alterado pelo próprio usuário, em Meu perfil.";

    @PutMapping("/{id}")
    public ResponseEntity<UsuarioDTO> atualizar(@PathVariable String id, @RequestBody @Valid AtualizarUsuarioDTO dto,
                                                HttpServletRequest request) {
        requireGestaoUsuarios();
        String clinicaId = AuthContextHelper.currentClinicaId();
        User currentUser = AuthContextHelper.currentUser();

        User user = userRepository.findById(id)
                .filter(u -> clinicaId.equals(u.getClinicaId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuário não encontrado."));

        // Regras de negócio de segurança:
        boolean editandoProprietario = user.getRole() == RoleEnum.PROPRIETARIO;
        boolean editandoASiMesmo = user.getId().equals(currentUser.getId());
        if (editandoProprietario && !editandoASiMesmo) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Somente o proprietário pode editar seus próprios dados.");
        }
        if (editandoProprietario && dto.getRole() != RoleEnum.PROPRIETARIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Não é possível remover o papel de proprietário.");
        }
        if (!editandoProprietario && dto.getRole() == RoleEnum.PROPRIETARIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Só existe um proprietário por " + denominacaoService.atual().termo() + ".");
        }
        exigirDonoParaAlterarSocio(currentUser, user);
        exigirDonoParaPromoverASocio(currentUser, user.getRole(), dto.getRole());

        // Credenciais só pelo titular (Meu perfil ou Esqueci minha senha); o e-mail de convite pendente ainda pode ser corrigido
        if (dto.getNovaSenha() != null && !dto.getNovaSenha().isEmpty()) {
            throw new CampoInvalidoException("novaSenha", MSG_SENHA_DE_TERCEIRO);
        }
        String email = FormatadorTexto.email(dto.getEmail());
        if (!user.getEmail().equalsIgnoreCase(email) && !user.pendenteAtivacao()) {
            throw new CampoInvalidoException("email", MSG_EMAIL_DE_TERCEIRO);
        }
        if (!user.getEmail().equalsIgnoreCase(email) && userLookupService.emailEmUso(email, clinicaId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "E-mail já cadastrado " + denominacaoService.atual().nesta() + ".");
        }

        Set<PermissaoEnum> permissoesAntes = user.permissoesEfetivas();
        boolean reconvidar = user.pendenteAtivacao() && Boolean.TRUE.equals(user.getAtivo())
                && !user.getEmail().equalsIgnoreCase(email);

        user.setName(dto.getName());
        user.setEmail(email);
        user.setRole(dto.getRole());
        user.setPermissoes(dto.getPermissoes());
        Set<PermissaoEnum> permissoesDepois = user.permissoesEfetivas();
        exigirDonoParaConceder(currentUser, permissoesAntes, permissoesDepois);
        EscopoGoogleCalendarEnum escopoAntes = user.escopoGoogleEfetivo();
        exigirDonoParaMudarEscopo(currentUser, escopoAntes, dto.getEscopoGoogleCalendar());
        if (dto.getEscopoGoogleCalendar() != null) {
            user.setEscopoGoogleCalendar(dto.getEscopoGoogleCalendar());
        }

        boolean dentistaMudou = aplicarVinculos(user, dto, currentUser, permissoesAntes);

        user.setUpdatedAt(LocalDateTime.now());

        if (reconvidar) {
            conviteUsuarioService.registrarEnvio(clinicaId, user.getId());
        }
        User salvo = salvar(user);
        // Trocar ou retirar o cadastro vinculado pode devolver o acesso: o prazo sem clínica recomeça do zero
        contaService.atualizarSemVinculoAtivo(salvo.getContaId());
        if (reconvidar) {
            // O link antigo está na caixa do endereço anterior
            conviteUsuarioService.enviar(salvo, currentUser, request.getRemoteAddr());
        }
        if (permissoesAntes.contains(PermissaoEnum.INTEGRACAO_GOOGLE_CALENDAR)
                && !permissoesDepois.contains(PermissaoEnum.INTEGRACAO_GOOGLE_CALENDAR)) {
            conexaoGoogleService.pausar(clinicaId, salvo.getId());
        }
        if (dto.getEscopoGoogleCalendar() != null || dentistaMudou) {
            conexaoGoogleService.aplicarNovoEscopo(salvo);
        }
        return ResponseEntity.ok(dto(salvo));
    }

    /** @return se o dentista vinculado mudou */
    private boolean aplicarVinculos(User user, AtualizarUsuarioDTO dto, User ator, Set<PermissaoEnum> permissoesAntes) {
        String funcionarioId = dto.getFuncionarioId() == null ? user.getFuncionarioId() : vazioParaNulo(dto.getFuncionarioId());
        String dentistaId = dto.getDentistaId() == null ? user.getDentistaId() : vazioParaNulo(dto.getDentistaId());
        boolean funcionarioMudou = !Objects.equals(funcionarioId, user.getFuncionarioId());
        boolean dentistaMudou = !Objects.equals(dentistaId, user.getDentistaId());

        if ((funcionarioMudou || dentistaMudou) && !ehDono(ator)) {
            if (user.getId().equals(ator.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Somente o proprietário ou sócio pode alterar o próprio vínculo.");
            }
            boolean google = permissoesAntes.contains(PermissaoEnum.INTEGRACAO_GOOGLE_CALENDAR)
                    || user.permissoesEfetivas().contains(PermissaoEnum.INTEGRACAO_GOOGLE_CALENDAR);
            if (dentistaMudou && google) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Somente o proprietário ou sócio pode alterar o dentista vinculado a usuários com Google Agenda.");
            }
        }
        if (funcionarioMudou && funcionarioId != null) {
            vinculoUsuarioService.conferirFuncionario(funcionarioId, user.getId(), user.getClinicaId());
        }
        if (dentistaMudou && dentistaId != null) {
            vinculoUsuarioService.conferirDentista(dentistaId, user.getId(), user.getClinicaId());
        }
        user.setFuncionarioId(funcionarioId);
        user.setDentistaId(dentistaId);
        return dentistaMudou;
    }

    /** Cadastros simultâneos passam juntos pela checagem de e-mail; quem decide é o índice único. */
    private User salvar(User user) {
        try {
            return userRepository.save(user);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "E-mail já cadastrado " + denominacaoService.atual().nesta() + ".");
        }
    }

    private static String vazioParaNulo(String valor) {
        return valor == null || valor.isBlank() ? null : valor.trim();
    }

    @PostMapping("/{id}/reenviar-convite")
    public ResponseEntity<MensagemDTO> reenviarConvite(@PathVariable String id, HttpServletRequest request) {
        requireGestaoUsuarios();
        String clinicaId = AuthContextHelper.currentClinicaId();
        User ator = AuthContextHelper.currentUser();

        User user = userRepository.findById(id)
                .filter(u -> clinicaId.equals(u.getClinicaId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuário não encontrado."));
        exigirDonoParaAlterarSocio(ator, user);
        return ResponseEntity.ok(conviteUsuarioService.reenviar(user, ator, request.getRemoteAddr()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> inativar(@PathVariable String id) {
        requireGestaoUsuarios();
        String clinicaId = AuthContextHelper.currentClinicaId();

        User user = userRepository.findById(id)
                .filter(u -> clinicaId.equals(u.getClinicaId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuário não encontrado."));

        if (user.getRole() == RoleEnum.PROPRIETARIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Não é possível inativar o proprietário.");
        }
        exigirDonoParaAlterarSocio(AuthContextHelper.currentUser(), user);
        if (user.getId().equals(AuthContextHelper.currentUserId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Não é possível inativar a si mesmo.");
        }

        user.setAtivo(false);
        user.setUpdatedAt(LocalDateTime.now());
        userRepository.save(user);
        conviteUsuarioService.invalidar(user);
        conexaoGoogleService.desconectarDoUsuario(clinicaId, user.getId());
        fotoUsuarioService.removerCopiaDoVinculo(user);
        contaService.atualizarSemVinculoAtivo(user.getContaId());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/reativar")
    public ResponseEntity<UsuarioDTO> reativar(@PathVariable String id) {
        requireGestaoUsuarios();
        String clinicaId = AuthContextHelper.currentClinicaId();

        User user = userRepository.findById(id)
                .filter(u -> clinicaId.equals(u.getClinicaId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuário não encontrado."));

        exigirDonoParaAlterarSocio(AuthContextHelper.currentUser(), user);
        if (!Boolean.TRUE.equals(user.getAtivo())) {
            planoLimiteService.exigirVagaUsuario(clinicaId);
        }

        user.setAtivo(true);
        user.setUpdatedAt(LocalDateTime.now());
        User salvo = userRepository.save(user);
        contaService.atualizarSemVinculoAtivo(salvo.getContaId());
        return ResponseEntity.ok(dto(salvo));
    }
}
