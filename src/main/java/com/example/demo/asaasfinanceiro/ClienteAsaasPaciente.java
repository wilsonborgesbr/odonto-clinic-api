package com.example.demo.asaasfinanceiro;

import com.example.demo.asaasfinanceiro.AsaasClinicaClient.Acesso;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.EnderecoCliente;
import com.example.demo.asaasfinanceiro.AsaasClinicaClient.NovoCliente;
import com.example.demo.asaasfinanceiro.ConexaoAsaasFinanceiroService.ConexaoAtiva;
import com.example.demo.model.AsaasPacienteVinculo;
import com.example.demo.model.Endereco;
import com.example.demo.model.Paciente;
import com.example.demo.repository.AsaasPacienteVinculoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Quem paga (ou toma o serviço da nota) e o cliente correspondente na conta Asaas da clínica. Usado pela cobrança e pela
 * NFS-e. Cliente que a clínica já tinha no Asaas nunca é sobrescrito; o criado pelo Bokka é mantido em dia. Nenhum dado
 * do paciente (CPF, endereço, contato) vai para o log.
 */
@Component
public class ClienteAsaasPaciente {

    private static final Logger log = LoggerFactory.getLogger(ClienteAsaasPaciente.class);

    public static final String ACAO_COBRANCA = "gerar a cobrança";
    public static final String ACAO_NOTA_FISCAL = "emitir a nota fiscal";

    /** Responsável legal (com nome e CPF) ou o próprio paciente. O toString não mostra nome nem CPF. */
    public record Pagador(String nome, String cpf, boolean responsavel) {
        @Override
        public String toString() {
            return "Pagador[responsavel=" + responsavel + "]";
        }
    }

    /** Situação do endereço do cliente no Asaas antes de emitir a nota. */
    public enum SituacaoEndereco { SINCRONIZADO, CLIENTE_DA_CLINICA }

    private final AsaasPacienteVinculoRepository vinculos;
    private final AsaasClinicaClient client;

    public ClienteAsaasPaciente(AsaasPacienteVinculoRepository vinculos, AsaasClinicaClient client) {
        this.vinculos = vinculos;
        this.client = client;
    }

    // ───────────── pagador ─────────────

    public static String msgCpfPaciente(String acao) {
        return "O CPF do paciente está vazio ou inválido. Corrija o cadastro do paciente para " + acao + ".";
    }

    public static String msgCpfResponsavel(String acao) {
        return "O CPF do responsável pelo paciente está inválido. Corrija o cadastro do paciente para " + acao + ".";
    }

    public static String msgNomePaciente(String acao) {
        return "O nome do paciente está vazio. Corrija o cadastro do paciente para " + acao + ".";
    }

    /** Responsável com nome e CPF preenchidos paga pelo paciente; senão, o próprio paciente. CPF sempre validado. */
    public static Pagador pagador(Paciente p, String acao) {
        String cpfResponsavel = Cpf.digitos(p.getResponsavelCpf());
        if (cpfResponsavel != null && p.getResponsavelNome() != null && !p.getResponsavelNome().isBlank()) {
            if (!Cpf.valido(cpfResponsavel)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, msgCpfResponsavel(acao));
            }
            return new Pagador(p.getResponsavelNome().trim(), cpfResponsavel, true);
        }
        if (p.getNomeCompleto() == null || p.getNomeCompleto().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, msgNomePaciente(acao));
        }
        String cpf = Cpf.digitos(p.getCpf());
        if (!Cpf.valido(cpf)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, msgCpfPaciente(acao));
        }
        return new Pagador(p.getNomeCompleto().trim(), cpf, false);
    }

    /**
     * Endereço completo que a NFS-e exige (CEP válido, logradouro, número, bairro, cidade e estado): 400 apontando o que
     * falta no cadastro do paciente. A mensagem cita só o nome dos campos, nunca o conteúdo.
     */
    public static void exigirEnderecoCompleto(Paciente p) {
        Endereco e = p.getEndereco();
        List<String> faltam = new ArrayList<>();
        String cep = e == null || e.getCep() == null ? "" : e.getCep().replaceAll("\\D", "");
        if (cep.length() != 8) faltam.add("CEP");
        if (e == null || vazio(e.getLogradouro())) faltam.add("logradouro");
        if (e == null || vazio(e.getNumero())) faltam.add("número");
        if (e == null || vazio(e.getBairro())) faltam.add("bairro");
        if (e == null || vazio(e.getCidade())) faltam.add("cidade");
        if (e == null || vazio(e.getEstado())) faltam.add("estado");
        if (!faltam.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "O endereço do paciente está incompleto (falta "
                    + juntar(faltam) + "). Corrija o cadastro do paciente para emitir a nota fiscal.");
        }
    }

    // ───────────── cliente (customer) ─────────────

    /**
     * Vínculo válido (mesma conexão e mesmo pagador) é reaproveitado; o cliente criado pelo Bokka é atualizado quando o
     * cadastro do paciente mudou. Sem vínculo: reaproveita o cliente que a clínica já tinha no Asaas com o mesmo CPF
     * (sem sobrescrever nada), senão cria.
     */
    public String resolver(ConexaoAtiva conexao, String clinicaId, Paciente paciente, Pagador pagador) {
        Acesso acesso = conexao.acesso();
        AsaasPacienteVinculo v = vinculos.findByClinicaIdAndPacienteId(clinicaId, paciente.getId()).orElse(null);
        LocalDateTime agora = LocalDateTime.now();
        if (v != null && v.getAsaasCustomerId() != null && Objects.equals(v.getConexaoDesde(), conexao.conectadoEm())
                && pagador.cpf().equals(v.getPagadorCpfCnpj())) {
            if (!Boolean.TRUE.equals(v.getCriadoPeloBokka()) || !cadastroMudou(paciente, v)) {
                return v.getAsaasCustomerId();
            }
            try {
                NovoCliente novo = novoCliente(paciente, pagador);
                client.atualizarCliente(acesso, v.getAsaasCustomerId(), novo);
                v.setUltimaAtualizacaoCadastroEm(agora);
                v.setEnderecoSincronizadoEm(novo.endereco() != null ? agora : null);
                v.setUpdatedAt(agora);
                vinculos.save(v);
                return v.getAsaasCustomerId();
            } catch (AsaasClinicaApiException e) {
                if (e.indisponivel() || e.chaveRecusada()) {
                    throw e;
                }
                if (!e.naoEncontrado()) {
                    // Dado de contato que o Asaas não aceitou: cobra mesmo assim com o cadastro que já está lá
                    log.warn("Asaas não atualizou o cliente do paciente {} na clínica {}: {}", paciente.getId(), clinicaId, e.getMessage());
                    return v.getAsaasCustomerId();
                }
            }
        }

        String customer = client.buscarClientePorCpfCnpj(acesso, pagador.cpf());
        boolean criado = false;
        boolean comEndereco = false;
        if (customer == null) {
            NovoCliente novo = novoCliente(paciente, pagador);
            try {
                customer = client.criarCliente(acesso, novo);
                comEndereco = novo.endereco() != null;
            } catch (AsaasClinicaApiException e) {
                // Um CEP que o Asaas não reconhece não pode impedir a cobrança; a NFS-e sincroniza o endereço antes de emitir
                if (novo.endereco() == null || e.indisponivel() || e.chaveRecusada()) {
                    throw e;
                }
                log.warn("Asaas recusou o cliente com endereço do paciente {} na clínica {} (HTTP {}): criando sem endereço.",
                        paciente.getId(), clinicaId, e.status());
                customer = client.criarCliente(acesso, novo.semEndereco());
            }
            criado = true;
        }
        AsaasPacienteVinculo novo = v != null ? v : AsaasPacienteVinculo.builder()
                .clinicaId(clinicaId).pacienteId(paciente.getId()).createdAt(agora).build();
        novo.setAsaasCustomerId(customer);
        novo.setPagadorCpfCnpj(pagador.cpf());
        novo.setCriadoPeloBokka(criado);
        novo.setConexaoDesde(conexao.conectadoEm());
        novo.setUltimaAtualizacaoCadastroEm(agora);
        novo.setEnderecoSincronizadoEm(comEndereco ? agora : null);
        novo.setUpdatedAt(agora);
        try {
            vinculos.save(novo);
        } catch (DuplicateKeyException e) {
            // Outra cobrança do mesmo paciente gravou o vínculo agora: o cliente resolvido continua valendo
        }
        return customer;
    }

    /**
     * Antes da NFS-e: o cliente criado pelo Bokka recebe o endereço atual do paciente quando ainda não o tem (criado
     * antes da Fase 1 ou pelo caminho sem endereço) ou quando o cadastro mudou depois. Cliente que a clínica já tinha no
     * Asaas (ou de outro vínculo) nunca é sobrescrito: devolve CLIENTE_DA_CLINICA para a tela orientar a conferir no
     * painel do Asaas se a nota for recusada. Recusa do Asaas sobe como {@link AsaasClinicaApiException}.
     */
    public SituacaoEndereco garantirEndereco(ConexaoAtiva conexao, String clinicaId, Paciente paciente, Pagador pagador, String customerId) {
        AsaasPacienteVinculo v = vinculos.findByClinicaIdAndPacienteId(clinicaId, paciente.getId()).orElse(null);
        if (v == null || !Objects.equals(v.getAsaasCustomerId(), customerId) || !Boolean.TRUE.equals(v.getCriadoPeloBokka())
                || !pagador.cpf().equals(v.getPagadorCpfCnpj())) {
            return SituacaoEndereco.CLIENTE_DA_CLINICA;
        }
        boolean emDia = v.getEnderecoSincronizadoEm() != null && (paciente.getUpdatedAt() == null
                || !paciente.getUpdatedAt().isAfter(v.getEnderecoSincronizadoEm()));
        if (emDia) {
            return SituacaoEndereco.SINCRONIZADO;
        }
        client.atualizarCliente(conexao.acesso(), customerId, novoCliente(paciente, pagador));
        LocalDateTime agora = LocalDateTime.now();
        v.setEnderecoSincronizadoEm(agora);
        v.setUltimaAtualizacaoCadastroEm(agora);
        v.setUpdatedAt(agora);
        vinculos.save(v);
        log.info("Endereço do cliente Asaas do paciente {} sincronizado na clínica {}.", paciente.getId(), clinicaId);
        return SituacaoEndereco.SINCRONIZADO;
    }

    /** Cliente removido no painel do Asaas, por exemplo: a próxima tentativa resolve o cliente de novo. */
    public void esquecer(String clinicaId, String pacienteId) {
        vinculos.findByClinicaIdAndPacienteId(clinicaId, pacienteId).ifPresent(vinculos::delete);
    }

    private static boolean cadastroMudou(Paciente paciente, AsaasPacienteVinculo v) {
        return paciente.getUpdatedAt() != null && (v.getUltimaAtualizacaoCadastroEm() == null
                || paciente.getUpdatedAt().isAfter(v.getUltimaAtualizacaoCadastroEm()));
    }

    /** Contato só quando tem formato aceitável: e-mail ou celular malformado não pode impedir a cobrança. */
    static NovoCliente novoCliente(Paciente p, Pagador pagador) {
        String email = p.getEmail() != null && p.getEmail().trim().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") ? p.getEmail().trim() : null;
        String celular = Cpf.digitos(p.getTelefoneCelular());
        if (celular != null && celular.length() != 10 && celular.length() != 11) {
            celular = null;
        }
        return new NovoCliente(pagador.nome(), pagador.cpf(), email, celular, null, endereco(p.getEndereco()));
    }

    /** Endereço do paciente (o responsável legal mora com ele); nulo quando não há nada preenchido. */
    private static EnderecoCliente endereco(Endereco e) {
        if (e == null || Stream.of(e.getCep(), e.getLogradouro(), e.getNumero(), e.getComplemento(), e.getBairro())
                .allMatch(ClienteAsaasPaciente::vazio)) {
            return null;
        }
        return new EnderecoCliente(e.getCep(), e.getLogradouro(), e.getNumero(), e.getComplemento(), e.getBairro());
    }

    private static boolean vazio(String v) {
        return v == null || v.isBlank();
    }

    private static String juntar(List<String> itens) {
        if (itens.size() == 1) return itens.get(0);
        return String.join(", ", itens.subList(0, itens.size() - 1)) + " e " + itens.get(itens.size() - 1);
    }
}
