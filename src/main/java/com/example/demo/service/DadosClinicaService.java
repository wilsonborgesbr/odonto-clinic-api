package com.example.demo.service;

import com.example.demo.dto.ClinicaDTOs.AlterarDados;
import com.example.demo.dto.ClinicaDTOs.DadosClinica;
import com.example.demo.enums.DenominacaoEnum;
import com.example.demo.enums.TipoPessoaEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.Clinica;
import com.example.demo.model.Endereco;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FormatadorTexto;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.function.Supplier;

/** Dados cadastrais da clínica: todos leem, só proprietário ou sócio altera. Grava só estes campos (o resto da clínica fica intacto). */
@Service
public class DadosClinicaService {

    static final int MAX_NOME = 120;
    static final int MAX_RAZAO = 150;
    static final String MSG_TIPO = "Selecione pessoa física ou pessoa jurídica.";
    static final String MSG_DENOMINACAO = "Selecione clínica ou consultório.";
    static final String MSG_RAZAO_LONGA = "A razão social deve ter no máximo 150 caracteres.";

    private final MongoTemplate mongoTemplate;

    public DadosClinicaService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public DadosClinica consultar() {
        Clinica c = mongoTemplate.findById(AuthContextHelper.currentClinicaId(), Clinica.class);
        if (c == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Clínica não encontrada.");
        }
        TipoPessoaEnum tipo = c.tipoPessoaEfetivo();
        boolean pf = tipo == TipoPessoaEnum.PF;
        return new DadosClinica(tipo, c.denominacaoEfetiva(), c.getNome(), pf ? null : c.getRazaoSocial(), pf ? null : c.getCnpj(),
                pf ? c.getCpf() : null, c.getTelefone(), c.getEmailContato(), c.getEndereco());
    }

    public DadosClinica alterar(AlterarDados pedido) {
        Clinica atual = mongoTemplate.findById(AuthContextHelper.currentClinicaId(), Clinica.class);
        if (!AuthContextHelper.currentUser().temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    msgSoDono(atual == null ? DenominacaoEnum.CLINICA : atual.denominacaoEfetiva()));
        }
        AlterarDados p = pedido == null ? new AlterarDados(null, null, null, null, null, null, null, null, null) : pedido;
        TipoPessoaEnum tipo;
        try {
            tipo = p.tipoPessoa() == null ? null : TipoPessoaEnum.valueOf(p.tipoPessoa().trim());
        } catch (IllegalArgumentException e) {
            tipo = null;
        }
        if (tipo == null) {
            throw new CampoInvalidoException("tipoPessoa", MSG_TIPO);
        }
        DenominacaoEnum denominacao;
        try {
            denominacao = DenominacaoEnum.doPedido(p.denominacao());
        } catch (IllegalArgumentException e) {
            throw new CampoInvalidoException("denominacao", MSG_DENOMINACAO);
        }
        boolean pf = tipo == TipoPessoaEnum.PF;
        // O termo que valerá depois de salvar: PJ sem o campo (tela antiga) mantém a escolha gravada
        DenominacaoEnum termo = pf ? DenominacaoEnum.CONSULTORIO
                : denominacao != null ? denominacao
                : atual != null && atual.getDenominacao() != null ? atual.getDenominacao() : DenominacaoEnum.CLINICA;
        String nome = texto(p.nome());
        if (nome == null) {
            throw new CampoInvalidoException("nome", "Informe o nome " + termo.da() + ".");
        }
        if (nome.length() > MAX_NOME) {
            throw new CampoInvalidoException("nome", "O nome " + termo.da() + " deve ter no máximo " + MAX_NOME + " caracteres.");
        }
        // PF guarda só o CPF; PJ, razão social e CNPJ. O que não é do tipo é limpo, mesmo se enviado
        String razao = pf ? null : texto(p.razaoSocial());
        if (razao != null && razao.length() > MAX_RAZAO) {
            throw new CampoInvalidoException("razaoSocial", MSG_RAZAO_LONGA);
        }
        String cnpj = pf ? null : campo("cnpj", () -> FormatadorTexto.cnpj(p.cnpj()));
        String cpf = pf ? campo("cpf", () -> FormatadorTexto.cpf(p.cpf())) : null;
        String telefone = campo("telefone", () -> FormatadorTexto.telefoneCentral(p.telefone(), "Telefone"));
        String email = campo("emailContato", () -> FormatadorTexto.email(p.emailContato()));
        Endereco endereco = p.endereco();
        FormatadorTexto.normalizar(endereco);

        Update u = new Update().set("nome", nome).set("tipoPessoa", tipo).set("updatedAt", LocalDateTime.now());
        if (pf) {
            u.unset("denominacao");
        } else if (denominacao != null) {
            u.set("denominacao", denominacao);
        }
        definir(u, "cpf", cpf);
        definir(u, "razaoSocial", razao);
        definir(u, "cnpj", cnpj);
        definir(u, "telefone", telefone);
        definir(u, "emailContato", email);
        definir(u, "endereco", endereco);
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(AuthContextHelper.currentClinicaId())), u, Clinica.class);
        return consultar();
    }

    static String msgSoDono(DenominacaoEnum d) {
        return "Somente o proprietário ou sócio pode alterar os dados " + d.da() + ".";
    }

    /** As validações de formato do cadastro dão erro geral; aqui o erro vai para o campo. */
    private static String campo(String nome, Supplier<String> normalizar) {
        try {
            return normalizar.get();
        } catch (ResponseStatusException e) {
            throw new CampoInvalidoException(nome, e.getReason());
        }
    }

    private static String texto(String valor) {
        return valor == null || valor.isBlank() ? null : valor.trim();
    }

    private static void definir(Update u, String campo, Object valor) {
        if (valor == null) {
            u.unset(campo);
        } else {
            u.set(campo, valor);
        }
    }
}
