package com.example.demo.service;

import com.example.demo.dto.SelecaoClinicaDTO.ClinicaOpcao;
import com.example.demo.model.Clinica;
import com.example.demo.model.Conta;
import com.example.demo.model.LogoClinica;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.Objects;

/** Regras da Conta que dependem dos vínculos (docs/contrato-conta-unica.md). */
@Service
public class ContaService {

    private final MongoTemplate mongoTemplate;
    private final ClinicaRepository clinicaRepository;
    private final AcessoUsuarioService acessoUsuarioService;

    public ContaService(MongoTemplate mongoTemplate, ClinicaRepository clinicaRepository,
                        AcessoUsuarioService acessoUsuarioService) {
        this.mongoTemplate = mongoTemplate;
        this.clinicaRepository = clinicaRepository;
        this.acessoUsuarioService = acessoUsuarioService;
    }

    /** Vínculos da conta que dão acesso hoje (vínculo e cadastro ativos, clínica ativa). */
    public List<User> vinculosAtivos(String contaId) {
        return mongoTemplate.find(Query.query(Criteria.where("contaId").is(contaId)), User.class).stream()
                .filter(u -> acessoUsuarioService.podeEntrar(u) && clinicaRepository.existsByIdAndAtivoTrue(u.getClinicaId()))
                .toList();
    }

    public boolean temVinculoAtivo(String contaId) {
        return !vinculosAtivos(contaId).isEmpty();
    }

    /** Vínculo ativo da conta numa clínica (para trocar de clínica e para o logotipo da tela de escolha). */
    public java.util.Optional<User> vinculoAtivo(String contaId, String clinicaId) {
        if (contaId == null || clinicaId == null) {
            return java.util.Optional.empty();
        }
        return vinculosAtivos(contaId).stream().filter(u -> clinicaId.equals(u.getClinicaId())).findFirst();
    }

    /** Clínicas em que a conta do logado tem acesso; no modelo anterior (sem conta), só a atual. */
    public List<com.example.demo.dto.MinhaClinicaDTO> minhasClinicas(User logado) {
        List<User> vinculos = logado.getContaId() == null ? List.of(logado) : vinculosAtivos(logado.getContaId());
        List<Clinica> clinicas = clinicaRepository.findAllById(vinculos.stream().map(User::getClinicaId).toList());
        return opcoes(clinicas).stream()
                .map(o -> new com.example.demo.dto.MinhaClinicaDTO(o.id(), o.nome(), o.logotipoAtualizadoEm(),
                        o.id().equals(logado.getClinicaId())))
                .toList();
    }

    /** Opções da tela de escolha, por nome, com a versão do logotipo (sem ler a imagem). */
    public List<ClinicaOpcao> opcoes(List<Clinica> clinicas) {
        Query logos = Query.query(Criteria.where("_id").in(clinicas.stream().map(Clinica::getId).toList()));
        logos.fields().include("atualizadoEm");
        Map<String, LocalDateTime> versoes = mongoTemplate.find(logos, LogoClinica.class).stream()
                .filter(l -> l.getAtualizadoEm() != null)
                .collect(Collectors.toMap(LogoClinica::getClinicaId, LogoClinica::getAtualizadoEm));
        return clinicas.stream()
                .map(c -> new ClinicaOpcao(c.getId(), c.getNome(), versoes.get(c.getId())))
                .sorted(Comparator.comparing(ClinicaOpcao::nome, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /**
     * Recalcula {@code semVinculoAtivoDesde}: limpa se algum vínculo dá acesso; senão grava agora, só se ainda não havia
     * data (a contagem dos 12 meses começa quando o último vínculo deixou de valer). Sem conta, não faz nada.
     */
    public void atualizarSemVinculoAtivo(String contaId) {
        if (contaId == null) {
            return;
        }
        if (temVinculoAtivo(contaId)) {
            // A exclusão pedida pelo titular não é desfeita por um vínculo ainda ativo
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(contaId)
                            .and("avisoInatividadeEnviadoEm").ne(Conta.EXCLUSAO_PEDIDA_PELO_TITULAR).orOperator(
                            Criteria.where("semVinculoAtivoDesde").exists(true), Criteria.where("avisoInatividadeEnviadoEm").exists(true))),
                    new Update().unset("semVinculoAtivoDesde").unset("avisoInatividadeEnviadoEm"), Conta.class);
        } else {
            mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(contaId).and("semVinculoAtivoDesde").exists(false)),
                    new Update().set("semVinculoAtivoDesde", LocalDateTime.now()), Conta.class);
        }
    }

    /** Cadastrar uma clínica é um ato posterior e incompatível com a exclusão pedida: retira a marca do pedido. */
    public void retirarPedidoDeExclusao(String contaId) {
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(contaId)
                        .and("avisoInatividadeEnviadoEm").is(Conta.EXCLUSAO_PEDIDA_PELO_TITULAR)),
                new Update().unset("semVinculoAtivoDesde").unset("avisoInatividadeEnviadoEm"), Conta.class);
    }

    /** Depois de inativar ou reativar um cadastro de funcionário ou dentista: recalcula as contas vinculadas a ele. */
    public void atualizarSemVinculoAtivoDoCadastro(String clinicaId, String campoCadastro, String cadastroId) {
        Collection<User> vinculados = mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(clinicaId)
                .and(campoCadastro).is(cadastroId).and("contaId").type(2)), User.class);
        vinculados.stream().map(User::getContaId).filter(Objects::nonNull).distinct().forEach(this::atualizarSemVinculoAtivo);
    }
}
