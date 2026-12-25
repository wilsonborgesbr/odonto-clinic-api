package com.example.demo.service;

import com.example.demo.dto.OrcamentoDTOs;
import com.example.demo.enums.EventoOrcamentoEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoDescontoEnum;
import com.example.demo.enums.TipoPessoaEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.Clinica;
import com.example.demo.model.ContaReceber;
import com.example.demo.model.Convenio;
import com.example.demo.model.Dentista;
import com.example.demo.model.Orcamento;
import com.example.demo.model.OrcamentoSequencia;
import com.example.demo.model.Paciente;
import com.example.demo.model.Procedimento;
import com.example.demo.model.User;
import com.example.demo.repository.ClinicaRepository;
import com.example.demo.repository.OrcamentoRepository;
import com.example.demo.repository.PacienteRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.CalculoOrcamento;
import com.example.demo.util.FusoBrasil;
import com.example.demo.util.FusoGravacao;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Orçamento do paciente, sem efeito financeiro: rascunho, envio, versões, recusa e cópia
 * (docs/plano-orcamento-paciente.md, seções 2 e 3). Toda consulta filtra pela clínica da sessão.
 */
@Service
public class OrcamentoService {

    static final String MSG_NAO_ENCONTRADO = "Orçamento não encontrado.";
    static final String MSG_PACIENTE = "Paciente não encontrado.";
    static final String MSG_ALTERADO = "Este orçamento foi alterado por outra pessoa. Atualize a página e tente novamente.";
    static final String MSG_JA_ENVIADO = "Este orçamento já foi enviado. Crie uma nova versão para alterá-lo.";
    static final String MSG_SITUACAO = "Esta ação não é possível na situação atual do orçamento.";
    static final String MSG_COM_SUCESSOR = "Já existe um orçamento enviado no lugar deste.";
    static final String MSG_PARTICULAR = "Para cobrar itens particulares deste paciente, altere o cadastro para Misto.";
    static final String MSG_PROCEDIMENTO = "Este procedimento não está mais disponível para orçamento.";
    public static final int VALIDADE_PADRAO_DIAS = 30;
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final OrcamentoRepository orcamentos;
    private final PacienteRepository pacientes;
    private final ClinicaRepository clinicas;
    private final OrcamentoLigacao ligacao;
    private final MongoTemplate mongoTemplate;

    public OrcamentoService(OrcamentoRepository orcamentos, PacienteRepository pacientes, ClinicaRepository clinicas,
                            OrcamentoLigacao ligacao, MongoTemplate mongoTemplate) {
        this.orcamentos = orcamentos;
        this.pacientes = pacientes;
        this.clinicas = clinicas;
        this.ligacao = ligacao;
        this.mongoTemplate = mongoTemplate;
    }

    // ───────────── leitura ─────────────

    public List<OrcamentoDTOs.Resumo> listar(String pacienteId) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        pacienteDaClinica(pacienteId, clinicaId);
        return orcamentos.findByClinicaIdAndPacienteIdOrderByCreatedAtDesc(clinicaId, pacienteId).stream()
                .map(OrcamentoApresentacao::resumo).toList();
    }

    public OrcamentoDTOs.Detalhe consultar(String id) {
        Orcamento o = daClinica(id);
        return OrcamentoApresentacao.detalhe(o, ativo(pacienteDaClinica(o.getPacienteId(), o.getClinicaId())));
    }

    public List<OrcamentoDTOs.ProcedimentoDisponivel> procedimentosDisponiveis(String pacienteId) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        pacienteDaClinica(pacienteId, clinicaId);
        return orcadosDisponiveis(null, pacienteId, clinicaId).stream()
                .map(p -> new OrcamentoDTOs.ProcedimentoDisponivel(p.getId(), p.getNomeProcedimento(), p.getDescricao(),
                        p.getDente(), p.getFaces(), p.getRegiao(), p.getDentistaId(), p.getConvenioId(),
                        p.getValor() == null ? null : Math.round(p.getValor() * 100), p.getFormaPagamento()))
                .toList();
    }

    // ───────────── rascunho ─────────────

    public OrcamentoDTOs.Detalhe criar(OrcamentoDTOs.Rascunho pedido) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        paciente(pedido.pacienteId(), clinicaId);
        Orcamento o = Orcamento.builder().clinicaId(clinicaId).pacienteId(pedido.pacienteId())
                .status(StatusOrcamentoEnum.RASCUNHO).createdAt(LocalDateTime.now()).build();
        preencher(o, pedido);
        // O número só é consumido depois de tudo validado
        o.setNumero(proximoNumero(clinicaId));
        o.setVersao(1);
        registrar(o, EventoOrcamentoEnum.CRIADO);
        return detalhe(orcamentos.save(o));
    }

    public OrcamentoDTOs.Detalhe editar(String id, OrcamentoDTOs.Rascunho pedido) {
        Orcamento o = buscar(id);
        exigirRascunho(o);
        exigirRevisao(o, pedido.revisao(), true);
        if (!o.getPacienteId().equals(pedido.pacienteId())) {
            throw new CampoInvalidoException("pacienteId", "O paciente do orçamento não pode ser alterado.");
        }
        preencher(o, pedido);
        return detalhe(salvar(o));
    }

    public void excluir(String id, Long revisao) {
        Orcamento o = buscar(id);
        exigirRascunho(o);
        exigirRevisao(o, revisao, true);
        // Se um envio parou no meio, o original volta ao que era. Antes de excluir, para a exclusão poder ser repetida
        ligacao.desfazer(o);
        long excluidos = mongoTemplate.remove(Query.query(Criteria.where("id").is(o.getId()).and("clinicaId").is(o.getClinicaId())
                .and("status").is(StatusOrcamentoEnum.RASCUNHO).and("revisao").is(o.getRevisao())), Orcamento.class)
                .getDeletedCount();
        if (excluidos == 0) {
            // Outro pedido enviou o rascunho neste intervalo: o original continua apontando para ele
            ligacao.refazerSeEnviado(o);
            throw conflito(MSG_ALTERADO);
        }
    }

    // ───────────── envio ─────────────

    public OrcamentoDTOs.Detalhe enviar(String id, Long revisao) {
        Orcamento o = buscar(id);
        exigirRascunho(o);
        exigirRevisao(o, revisao, true);
        Paciente paciente = paciente(o.getPacienteId(), o.getClinicaId());
        conferirParaEnvio(o, paciente);
        o.setRetrato(retrato(o.getClinicaId(), paciente, OrcamentoApresentacao.exibeDocumento(o)));

        ligacao.marcar(o);
        o.setStatus(StatusOrcamentoEnum.ENVIADO);
        o.setEnviadoEm(LocalDateTime.now());
        Orcamento.Evento envio = registrar(o, EventoOrcamentoEnum.ENVIADO);
        envio.setDescontoTipo(o.getDescontoTipo());
        envio.setDescontoValor(o.getDescontoValor());
        envio.setDescontoPor(o.getDescontoPor());
        Orcamento enviado;
        try {
            enviado = salvar(o);
        } catch (ResponseStatusException e) {
            // O original não pode ficar substituído por um rascunho
            ligacao.desfazerSeNaoEnviado(o);
            throw e;
        }
        ligacao.refazer(enviado);
        return detalhe(enviado);
    }

    public OrcamentoDTOs.Detalhe registrarWhatsapp(String id) {
        Orcamento o = buscar(id);
        if (o.getStatus() != StatusOrcamentoEnum.ENVIADO) {
            throw conflito(MSG_SITUACAO);
        }
        exigirValido(o);
        if (o.getSucessorId() != null) {
            throw conflito(MSG_COM_SUCESSOR);
        }
        registrar(o, EventoOrcamentoEnum.WHATSAPP);
        return detalhe(salvar(o));
    }

    // ───────────── versões e cópias ─────────────

    public OrcamentoDTOs.Detalhe novaVersao(String id) {
        Orcamento o = buscar(id);
        if (o.getStatus() != StatusOrcamentoEnum.ENVIADO) {
            throw conflito(o.getStatus() == StatusOrcamentoEnum.RASCUNHO ? MSG_SITUACAO : versaoIndisponivel(o));
        }
        exigirValido(o);
        var seguinte = orcamentos.findByClinicaIdAndNumeroAndVersao(o.getClinicaId(), o.getNumero(), o.getVersao() + 1);
        if (seguinte.isPresent() && seguinte.get().getStatus() == StatusOrcamentoEnum.RASCUNHO
                && (o.getSucessorId() == null || o.getSucessorId().equals(seguinte.get().getId()))) {
            return detalhe(seguinte.get());
        }
        if (o.getSucessorId() != null || seguinte.isPresent()) {
            throw conflito(MSG_COM_SUCESSOR);
        }

        Orcamento nova = copiar(o, o.getItens());
        nova.setNumero(o.getNumero());
        nova.setVersao(o.getVersao() + 1);
        nova.setValidade(o.getValidade());
        nova.setPagamento(o.getPagamento());
        nova.setPrevisaoInicio(o.getPrevisaoInicio());
        nova.setPrevisaoTermino(o.getPrevisaoTermino());
        // Mesmo desconto, mesmo autor
        nova.setDescontoPor(o.getDescontoPor());
        recalcular(nova);
        try {
            return detalhe(orcamentos.save(nova));
        } catch (DuplicateKeyException e) {
            // Dois pedidos ao mesmo tempo: o índice único deixa um só rascunho, e os dois o recebem
            return detalhe(orcamentos.findByClinicaIdAndNumeroAndVersao(o.getClinicaId(), o.getNumero(), o.getVersao() + 1)
                    .orElseThrow(() -> e));
        }
    }

    public OrcamentoDTOs.Detalhe duplicar(String id, boolean somenteNaoAprovados) {
        Orcamento o = buscar(id);
        // Em aprovação ou em correção a situação ainda vai mudar
        if (o.getStatus() == StatusOrcamentoEnum.RASCUNHO || o.getStatus() == StatusOrcamentoEnum.APROVANDO
                || o.getStatus() == StatusOrcamentoEnum.DESFAZENDO) {
            throw conflito(MSG_SITUACAO);
        }
        boolean restante = somenteNaoAprovados && o.getStatus() == StatusOrcamentoEnum.APROVADO_PARCIAL;
        if (restante && o.getSucessorId() != null) {
            throw conflito(MSG_COM_SUCESSOR);
        }
        List<Orcamento.Item> itens = somenteNaoAprovados
                ? o.getItens().stream().filter(i -> !Boolean.TRUE.equals(i.getAprovado())).toList()
                : o.getItens();
        if (itens.isEmpty()) {
            throw conflito("Todos os itens deste orçamento já foram aprovados.");
        }

        Orcamento copia = copiar(o, itens);
        if (restante && o.getAprovacao() != null) {
            copia.setRestanteDaAprovacaoId(o.getAprovacao().getId());
        }
        LocalDate hoje = FusoBrasil.hoje();
        copia.setValidade(hoje.plusDays(validadePadrao(clinica(o.getClinicaId()))));
        Orcamento.Pagamento pagamento = o.getPagamento();
        if (pagamento != null) {
            copia.setPagamento(pagamento.toBuilder()
                    .vencimentoEntrada(seNaoPassou(pagamento.getVencimentoEntrada(), hoje))
                    .primeiroVencimento(seNaoPassou(pagamento.getPrimeiroVencimento(), hoje))
                    .build());
        }
        copia.setPrevisaoInicio(seNaoPassou(o.getPrevisaoInicio(), hoje));
        copia.setPrevisaoTermino(seNaoPassou(o.getPrevisaoTermino(), hoje));
        Set<String> disponiveis = idsDisponiveis(origens(copia), o.getPacienteId(), o.getClinicaId());
        copia.getItens().forEach(i -> {
            if (i.getProcedimentoOrigemId() != null && !disponiveis.contains(i.getProcedimentoOrigemId())) {
                i.setProcedimentoOrigemId(null);
            }
        });
        // Só com parte dos itens, o desconto em reais é o que cabia a eles, e não o original inteiro
        if (copia.getDescontoTipo() == TipoDescontoEnum.VALOR && itens.size() < o.getItens().size()) {
            copia.setDescontoValor(itens.stream().mapToLong(Orcamento.Item::getDescontoCentavos).sum());
        }
        // Na cópia o desconto é uma concessão nova, de quem duplicou
        copia.setDescontoPor(temDesconto(copia) ? eu() : null);
        recalcular(copia);
        copia.setNumero(proximoNumero(o.getClinicaId()));
        copia.setVersao(1);
        return detalhe(orcamentos.save(copia));
    }

    // ───────────── recusa ─────────────

    public OrcamentoDTOs.Detalhe recusar(String id, OrcamentoDTOs.Recusa pedido) {
        Orcamento o = buscar(id);
        if (o.getStatus() != StatusOrcamentoEnum.ENVIADO) {
            throw conflito(MSG_SITUACAO);
        }
        if (o.getSucessorId() != null) {
            throw conflito(MSG_COM_SUCESSOR);
        }
        exigirRevisao(o, pedido.revisao(), false);
        LocalDate envio = FusoGravacao.noBrasil(o.getEnviadoEm()).toLocalDate();
        if (pedido.dataResposta().isBefore(envio) || pedido.dataResposta().isAfter(FusoBrasil.hoje())) {
            throw new CampoInvalidoException("dataResposta", "A data da resposta deve ficar entre o dia do envio e hoje.");
        }
        o.setStatus(StatusOrcamentoEnum.RECUSADO);
        o.setResposta(new Orcamento.Resposta(pedido.dataResposta(), pedido.motivo(), pedido.anotacao(), eu()));
        registrar(o, EventoOrcamentoEnum.RECUSADO);
        return detalhe(salvar(o));
    }

    public OrcamentoDTOs.Detalhe reabrir(String id) {
        Orcamento o = buscar(id);
        if (o.getStatus() != StatusOrcamentoEnum.RECUSADO) {
            throw conflito(MSG_SITUACAO);
        }
        if (o.getSucessorId() != null) {
            throw conflito(MSG_COM_SUCESSOR);
        }
        o.setStatus(StatusOrcamentoEnum.ENVIADO);
        o.setResposta(null);
        registrar(o, EventoOrcamentoEnum.REABERTO);
        return detalhe(salvar(o));
    }

    // ───────────── configuração ─────────────

    public OrcamentoDTOs.Configuracao configuracao() {
        Clinica clinica = clinica(AuthContextHelper.currentClinicaId());
        return new OrcamentoDTOs.Configuracao(validadePadrao(clinica), clinica.getObservacaoPadraoOrcamento());
    }

    public OrcamentoDTOs.Configuracao configurar(OrcamentoDTOs.Configuracao pedido) {
        if (!AuthContextHelper.currentUser().temAcessoTotal()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Somente o proprietário ou sócio pode alterar a configuração dos orçamentos.");
        }
        Update update = new Update().set("updatedAt", LocalDateTime.now());
        definir(update, "validadeOrcamentoDias", pedido.validadeDias());
        String observacao = pedido.observacaoPadrao();
        definir(update, "observacaoPadraoOrcamento", observacao == null || observacao.isBlank() ? null : observacao.trim());
        mongoTemplate.updateFirst(Query.query(Criteria.where("id").is(AuthContextHelper.currentClinicaId())), update, Clinica.class);
        return configuracao();
    }

    private static void definir(Update update, String campo, Object valor) {
        if (valor == null) {
            update.unset(campo);
        } else {
            update.set(campo, valor);
        }
    }

    // ───────────── regras do rascunho e do envio ─────────────

    private void preencher(Orcamento o, OrcamentoDTOs.Rascunho pedido) {
        String clinicaId = o.getClinicaId();
        Map<String, Orcamento.Item> anteriores = new HashMap<>();
        o.getItens().forEach(i -> anteriores.put(i.getId(), i));

        List<OrcamentoDTOs.Item> pedidos = pedido.itens() == null ? List.of() : pedido.itens();
        Map<String, Dentista> dentistasDaClinica = porId(Dentista.class, pedidos.stream().map(OrcamentoDTOs.Item::dentistaId),
                Dentista::getId, clinicaId);
        Map<String, Convenio> conveniosDaClinica = porId(Convenio.class, pedidos.stream().map(OrcamentoDTOs.Item::convenioId),
                Convenio::getId, clinicaId);
        Set<String> disponiveis = idsDisponiveis(pedidos.stream().map(p -> vazioParaNulo(p.procedimentoOrigemId()))
                .filter(Objects::nonNull).toList(), o.getPacienteId(), clinicaId);
        List<Orcamento.Item> itens = new ArrayList<>(pedidos.size());
        Set<String> ids = new HashSet<>();
        Set<String> origens = new HashSet<>();
        for (int i = 0; i < pedidos.size(); i++) {
            OrcamentoDTOs.Item p = pedidos.get(i);
            String campo = "itens[" + i + "].";
            // Id desconhecido não é aceito do cliente: o item é novo
            Orcamento.Item anterior = p.id() == null ? null : anteriores.get(p.id());
            String id = anterior == null ? new ObjectId().toHexString() : anterior.getId();
            if (!ids.add(id)) {
                throw new CampoInvalidoException(campo + "id", "Item repetido.");
            }
            String dentistaId = vazioParaNulo(p.dentistaId());
            String convenioId = vazioParaNulo(p.convenioId());
            String origem = vazioParaNulo(p.procedimentoOrigemId());
            // Vínculo novo: da clínica (o convênio, também ativo). O que o item já tinha não é reconferido
            if (dentistaId != null && (anterior == null || !dentistaId.equals(anterior.getDentistaId()))
                    && !dentistasDaClinica.containsKey(dentistaId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dentista não encontrado.");
            }
            if (convenioId != null && (anterior == null || !convenioId.equals(anterior.getConvenioId()))) {
                Convenio convenio = conveniosDaClinica.get(convenioId);
                if (convenio == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Convênio não encontrado.");
                }
                if (!Boolean.TRUE.equals(convenio.getAtivo())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, VinculoClinicaValidator.MSG_CONVENIO_INATIVO);
                }
            }
            if (origem != null) {
                if (!origens.add(origem)) {
                    throw new CampoInvalidoException(campo + "procedimentoOrigemId", "Procedimento repetido no orçamento.");
                }
                if (!disponiveis.contains(origem)) {
                    throw new CampoInvalidoException(campo + "procedimentoOrigemId", MSG_PROCEDIMENTO);
                }
            }
            itens.add(Orcamento.Item.builder().id(id).nomeProcedimento(p.nomeProcedimento()).descricao(p.descricao())
                    .dente(vazioParaNulo(p.dente())).faces(p.faces()).regiao(p.regiao()).dentistaId(dentistaId)
                    .convenioId(convenioId).valorCentavos(p.valorCentavos()).procedimentoOrigemId(origem).build());
        }
        if (pedido.previsaoInicio() != null && pedido.previsaoTermino() != null
                && pedido.previsaoTermino().isBefore(pedido.previsaoInicio())) {
            throw new CampoInvalidoException("previsaoTermino", "O término não pode ser anterior ao início.");
        }

        TipoDescontoEnum tipo = pedido.desconto() == null ? null : pedido.desconto().tipo();
        Long valor = pedido.desconto() == null ? null : pedido.desconto().valor();
        if (tipo == TipoDescontoEnum.PERCENTUAL && valor > CalculoOrcamento.CEM_POR_CENTO) {
            throw new CampoInvalidoException("desconto.valor", "O desconto não pode ser maior que o subtotal.");
        }
        boolean descontoMudou = tipo != o.getDescontoTipo() || !Objects.equals(valor, o.getDescontoValor());
        o.setDescontoTipo(tipo);
        o.setDescontoValor(valor);
        if (!temDesconto(o)) {
            o.setDescontoPor(null);
        } else if (descontoMudou) {
            o.setDescontoPor(eu());
        }

        conferirFaixas(pedido.pagamento());
        o.setItens(itens);
        o.setPagamento(pedido.pagamento());
        o.setValidade(pedido.validade() != null ? pedido.validade()
                : FusoBrasil.hoje().plusDays(validadePadrao(clinica(clinicaId))));
        o.setPrevisaoInicio(pedido.previsaoInicio());
        o.setPrevisaoTermino(pedido.previsaoTermino());
        o.setObservacoes(vazioParaNulo(pedido.observacoes()));
        // Omitido: na criação, o CPF de pessoa física fica oculto; na edição, mantém o gravado
        if (pedido.exibirDocumentoClinica() != null) {
            o.setExibirDocumentoClinica(pedido.exibirDocumentoClinica());
        } else if (o.getId() == null) {
            o.setExibirDocumentoClinica(clinica(clinicaId).tipoPessoaEfetivo() != TipoPessoaEnum.PF);
        }
        o.setUpdatedAt(LocalDateTime.now());
        recalcular(o);
    }

    /** Totais e rateio, sempre do servidor. Sem itens, tudo zero. */
    private static void recalcular(Orcamento o) {
        if (o.getItens().isEmpty()) {
            o.setSubtotalCentavos(0);
            o.setDescontoCentavos(0);
            o.setTotalCentavos(0);
            o.setTotalConvenioCentavos(0);
            return;
        }
        CalculoOrcamento.Valores valores = calcular(o);
        for (int i = 0; i < o.getItens().size(); i++) {
            o.getItens().get(i).setDescontoCentavos(valores.itens().get(i).descontoCentavos());
            o.getItens().get(i).setLiquidoCentavos(valores.itens().get(i).liquidoCentavos());
        }
        o.setSubtotalCentavos(valores.subtotalCentavos());
        o.setDescontoCentavos(valores.descontoCentavos());
        o.setTotalCentavos(valores.totalCentavos());
        o.setTotalConvenioCentavos(valores.totalConvenioCentavos());
    }

    private static CalculoOrcamento.Valores calcular(Orcamento o) {
        return CalculoOrcamento.calcularValores(
                o.getItens().stream()
                        .map(i -> new CalculoOrcamento.Item(i.getId(), i.getValorCentavos(), i.getConvenioId() != null))
                        .toList(),
                o.getDescontoTipo() == null ? null : new CalculoOrcamento.Desconto(o.getDescontoTipo(), o.getDescontoValor()));
    }

    /** Itens completos, validade e pagamento; preenche o retrato de cada item. */
    private void conferirParaEnvio(Orcamento o, Paciente paciente) {
        String clinicaId = o.getClinicaId();
        if (o.getItens().isEmpty()) {
            throw new CampoInvalidoException("itens", "Informe ao menos um item.");
        }
        boolean soConvenio = paciente.getTipoPaciente() == Paciente.TipoPaciente.CONVENIO;
        Map<String, Dentista> dentistasDaClinica = porId(Dentista.class, o.getItens().stream().map(Orcamento.Item::getDentistaId),
                Dentista::getId, clinicaId);
        Map<String, Convenio> conveniosDaClinica = porId(Convenio.class, o.getItens().stream().map(Orcamento.Item::getConvenioId),
                Convenio::getId, clinicaId);
        Set<String> disponiveis = idsDisponiveis(origens(o), o.getPacienteId(), clinicaId);
        for (int i = 0; i < o.getItens().size(); i++) {
            Orcamento.Item item = o.getItens().get(i);
            String campo = "itens[" + i + "].";
            // O "Orçado" pode ter ganho conta ou mudado desde que o rascunho foi salvo
            if (item.getProcedimentoOrigemId() != null && !disponiveis.contains(item.getProcedimentoOrigemId())) {
                throw conflito(OrcamentoAprovacaoService.indisponivel(item.getNomeProcedimento().getLabel(), item.getDente()));
            }
            Dentista dentista = item.getDentistaId() == null ? null : dentistasDaClinica.get(item.getDentistaId());
            if (dentista == null) {
                throw new CampoInvalidoException(campo + "dentistaId", "Selecione o profissional.");
            }
            Convenio convenio = null;
            if (item.getConvenioId() == null) {
                if (soConvenio) {
                    throw new CampoInvalidoException(campo + "convenioId", MSG_PARTICULAR);
                }
            } else {
                convenio = conveniosDaClinica.get(item.getConvenioId());
                if (convenio == null) {
                    throw new CampoInvalidoException(campo + "convenioId", "Convênio não encontrado.");
                }
                if (!Boolean.TRUE.equals(convenio.getAtivo())) {
                    throw new CampoInvalidoException(campo + "convenioId", VinculoClinicaValidator.MSG_CONVENIO_INATIVO);
                }
            }
            item.setProcedimentoRotulo(item.getNomeProcedimento().getLabel());
            item.setDentistaNome(dentista.getNomeCompleto());
            item.setDentistaCro(dentista.getCro());
            item.setConvenioNome(convenio == null ? null : convenio.getNome());
        }
        if (o.getValidade() == null || o.getValidade().isBefore(FusoBrasil.hoje())) {
            throw new CampoInvalidoException("validade", "A validade não pode ser anterior a hoje.");
        }
        recalcular(o);
        conferirPagamento(o);
    }

    /** No rascunho o pagamento pode estar incompleto, mas o que vier informado precisa estar na faixa. */
    private static void conferirFaixas(Orcamento.Pagamento p) {
        if (p == null) {
            return;
        }
        Long entrada = p.getEntradaCentavos();
        if (entrada != null && (entrada < 0 || entrada > CalculoOrcamento.VALOR_MAXIMO_DO_ITEM * CalculoOrcamento.MAXIMO_DE_ITENS)) {
            throw new CampoInvalidoException("pagamento.entradaCentavos", "Informe uma entrada válida.");
        }
        Integer parcelas = p.getNumeroParcelas();
        if (parcelas != null && (parcelas < 1 || parcelas > CalculoOrcamento.MAXIMO_DE_PARCELAS)) {
            throw new CampoInvalidoException("pagamento.numeroParcelas",
                    "O número de parcelas deve ficar entre 1 e " + CalculoOrcamento.MAXIMO_DE_PARCELAS + ".");
        }
    }

    private static void conferirPagamento(Orcamento o) {
        // Sem nada a cobrar do paciente, não há condições a congelar
        if (o.getTotalCentavos() == 0) {
            o.setPagamento(null);
            return;
        }
        Orcamento.Pagamento p = o.getPagamento();
        if (p == null) {
            throw new CampoInvalidoException("pagamento", "Informe as condições de pagamento.");
        }
        if (p.getNumeroParcelas() == null) {
            throw new CampoInvalidoException("pagamento.numeroParcelas", "Informe o número de parcelas.");
        }
        if (p.getFormaPagamento() == null) {
            throw new CampoInvalidoException("pagamento.formaPagamento", "Informe a forma de pagamento.");
        }
        if (p.getEntradaCentavos() == null) {
            p.setEntradaCentavos(0L);
        }
        CalculoOrcamento.planejar(calcular(o).itens(), new CalculoOrcamento.Pagamento(p.getEntradaCentavos(),
                p.getVencimentoEntrada(), p.getNumeroParcelas(), p.getPrimeiroVencimento()));
        LocalDate hoje = FusoBrasil.hoje();
        if (p.getEntradaCentavos() > 0 && p.getVencimentoEntrada().isBefore(hoje)) {
            throw new CampoInvalidoException("pagamento.vencimentoEntrada", "O vencimento não pode ser anterior a hoje.");
        }
        if (p.getPrimeiroVencimento().isBefore(hoje)) {
            throw new CampoInvalidoException("pagamento.primeiroVencimento", "O vencimento não pode ser anterior a hoje.");
        }
        if (p.getEntradaCentavos() > 0 && p.getPrimeiroVencimento().isBefore(p.getVencimentoEntrada())) {
            throw new CampoInvalidoException("pagamento.primeiroVencimento",
                    "O primeiro vencimento das parcelas não pode ser anterior ao da entrada.");
        }
    }

    private static String versaoIndisponivel(Orcamento o) {
        return o.getSucessorId() != null ? MSG_COM_SUCESSOR : MSG_SITUACAO;
    }

    /** Rascunho com os itens, o desconto e as observações do original; o resto fica por conta de quem chama. */
    private Orcamento copiar(Orcamento o, List<Orcamento.Item> itens) {
        Orcamento copia = Orcamento.builder()
                .clinicaId(o.getClinicaId()).pacienteId(o.getPacienteId())
                .status(StatusOrcamentoEnum.RASCUNHO).origemId(o.getId())
                .descontoTipo(o.getDescontoTipo()).descontoValor(o.getDescontoValor())
                .observacoes(o.getObservacoes())
                .exibirDocumentoClinica(o.getExibirDocumentoClinica())
                .itens(new ArrayList<>(itens.stream().map(i -> i.toBuilder()
                        .aprovado(null).procedimentoId(null).procedimentoRotulo(null)
                        .dentistaNome(null).dentistaCro(null).convenioNome(null).build()).toList()))
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build();
        registrar(copia, EventoOrcamentoEnum.CRIADO);
        return copia;
    }

    // ───────────── apoio ─────────────

    /** Para gravar: o paciente precisa estar ativo. */
    private Orcamento buscar(String id) {
        Orcamento o = daClinica(id);
        paciente(o.getPacienteId(), o.getClinicaId());
        return o;
    }

    Orcamento daClinica(String id) {
        return orcamentos.findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NAO_ENCONTRADO));
    }

    private Paciente pacienteDaClinica(String id, String clinicaId) {
        return pacientes.findByIdAndClinicaId(id, clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_PACIENTE));
    }

    Paciente paciente(String id, String clinicaId) {
        Paciente p = pacienteDaClinica(id, clinicaId);
        if (!ativo(p)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_PACIENTE);
        }
        return p;
    }

    private static boolean ativo(Paciente p) {
        return Boolean.TRUE.equals(p.getAtivo());
    }

    /** Uma consulta para todos os ids, sempre dentro da clínica. */
    private <T> Map<String, T> porId(Class<T> tipo, Stream<String> ids, Function<T, String> id, String clinicaId) {
        List<String> pedidos = ids.map(OrcamentoService::vazioParaNulo).filter(Objects::nonNull).distinct().toList();
        if (pedidos.isEmpty()) {
            return Map.of();
        }
        return mongoTemplate.find(Query.query(Criteria.where("clinicaId").is(clinicaId).and("id").in(pedidos)), tipo).stream()
                .collect(Collectors.toMap(id, Function.identity()));
    }

    private Clinica clinica(String clinicaId) {
        return clinicas.findById(clinicaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Clínica não encontrada."));
    }

    private static int validadePadrao(Clinica clinica) {
        return clinica.getValidadeOrcamentoDias() == null ? VALIDADE_PADRAO_DIAS : clinica.getValidadeOrcamentoDias();
    }

    private Orcamento.Retrato retrato(String clinicaId, Paciente paciente, boolean comDocumento) {
        Clinica c = clinica(clinicaId);
        return Orcamento.Retrato.builder().pacienteNome(paciente.getNomeCompleto()).clinicaNome(c.getNome())
                .clinicaDocumento(!comDocumento ? null : c.tipoPessoaEfetivo() == TipoPessoaEnum.PF ? c.getCpf() : c.getCnpj())
                .clinicaTelefone(c.getTelefone()).clinicaEmail(c.getEmailContato()).clinicaEndereco(c.getEndereco()).build();
    }

    /**
     * "Orçados" da clínica e do paciente, sem conta a receber e fora de outro orçamento aprovado. {@code ids} nulo traz
     * todos; são sempre duas consultas, qualquer que seja a quantidade.
     */
    private List<Procedimento> orcadosDisponiveis(Collection<String> ids, String pacienteId, String clinicaId) {
        if (ids != null && ids.isEmpty()) {
            return List.of();
        }
        Criteria filtro = Criteria.where("clinicaId").is(clinicaId).and("pacienteId").is(pacienteId)
                .and("status").is(StatusProcedimentoEnum.ORCADO).and("orcamentoId").is(null);
        if (ids != null) {
            filtro.and("id").in(ids);
        }
        List<Procedimento> orcados = mongoTemplate.find(Query.query(filtro), Procedimento.class);
        if (orcados.isEmpty()) {
            return orcados;
        }
        Set<String> comConta = new HashSet<>(mongoTemplate.findDistinct(
                Query.query(Criteria.where("clinicaId").is(clinicaId)
                        .and("procedimentoId").in(orcados.stream().map(Procedimento::getId).toList())),
                "procedimentoId", ContaReceber.class, String.class));
        return orcados.stream().filter(p -> !comConta.contains(p.getId())).toList();
    }

    Set<String> idsDisponiveis(Collection<String> ids, String pacienteId, String clinicaId) {
        return orcadosDisponiveis(ids, pacienteId, clinicaId).stream().map(Procedimento::getId).collect(Collectors.toSet());
    }

    private static List<String> origens(Orcamento o) {
        return o.getItens().stream().map(Orcamento.Item::getProcedimentoOrigemId).filter(Objects::nonNull).toList();
    }

    private int proximoNumero(String clinicaId) {
        return mongoTemplate.findAndModify(Query.query(Criteria.where("clinicaId").is(clinicaId)), new Update().inc("ultimo", 1),
                FindAndModifyOptions.options().upsert(true).returnNew(true), OrcamentoSequencia.class).getUltimo();
    }

    private Orcamento salvar(Orcamento o) {
        o.setUpdatedAt(LocalDateTime.now());
        try {
            return orcamentos.save(o);
        } catch (OptimisticLockingFailureException e) {
            throw conflito(MSG_ALTERADO);
        }
    }

    static Orcamento.Autor eu() {
        User user = AuthContextHelper.currentUser();
        return new Orcamento.Autor(user.getId(), user.getName(), LocalDateTime.now());
    }

    private static Orcamento.Evento registrar(Orcamento o, EventoOrcamentoEnum tipo) {
        Orcamento.Evento evento = new Orcamento.Evento(tipo, eu(), null, null, null);
        o.getHistorico().add(evento);
        return evento;
    }

    private static boolean temDesconto(Orcamento o) {
        return o.getDescontoValor() != null && o.getDescontoValor() > 0;
    }

    private static void exigirRascunho(Orcamento o) {
        if (o.getStatus() != StatusOrcamentoEnum.RASCUNHO) {
            throw conflito(MSG_JA_ENVIADO);
        }
    }

    private static void exigirRevisao(Orcamento o, Long revisao, boolean obrigatoria) {
        if (revisao == null && obrigatoria) {
            throw new CampoInvalidoException("revisao", "Informe a revisão do orçamento.");
        }
        if (revisao != null && !revisao.equals(o.getRevisao())) {
            throw conflito(MSG_ALTERADO);
        }
    }

    private static void exigirValido(Orcamento o) {
        if (OrcamentoApresentacao.vencido(o)) {
            throw conflito("Este orçamento venceu em " + DATA.format(o.getValidade())
                    + ". Duplique o orçamento para enviar outro.");
        }
    }

    /** Resposta de uma gravação: o paciente já foi conferido como ativo. */
    private static OrcamentoDTOs.Detalhe detalhe(Orcamento o) {
        return OrcamentoApresentacao.detalhe(o, true);
    }

    private static LocalDate seNaoPassou(LocalDate data, LocalDate hoje) {
        return data == null || data.isBefore(hoje) ? null : data;
    }

    private static String vazioParaNulo(String valor) {
        return valor == null || valor.isBlank() ? null : valor.trim();
    }

    private static ResponseStatusException conflito(String mensagem) {
        return new ResponseStatusException(HttpStatus.CONFLICT, mensagem);
    }
}
