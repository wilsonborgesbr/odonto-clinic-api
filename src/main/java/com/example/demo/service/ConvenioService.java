package com.example.demo.service;

import com.example.demo.model.Convenio;
import com.example.demo.repository.ConvenioRepository;
import com.example.demo.security.AuthContextHelper;
import com.example.demo.util.FormatadorTexto;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import com.example.demo.dto.ConvenioDTOs.AlterarTabela;
import com.example.demo.dto.ConvenioDTOs.CopiarTabela;
import com.example.demo.dto.ConvenioDTOs.ItemTabela;
import com.example.demo.dto.ConvenioDTOs.Reajuste;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.exception.CampoInvalidoException;
import com.example.demo.model.ItemTabelaConvenio;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class ConvenioService {

    @Autowired
    private DenominacaoService denominacaoService;

    @Autowired
    private ConvenioRepository convenioRepository;

    @Autowired
    private HistoricoTabelaService historicoTabelaService;

    @Autowired
    private org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;

    public static final String MSG_TABELA_ALTERADA =
            "Não foi possível salvar: a tabela foi alterada por outra pessoa. Atualize a página e tente novamente.";

    public Convenio criar(Convenio convenio) {
        FormatadorTexto.normalizar(convenio);
        String clinicaId = AuthContextHelper.currentClinicaId();
        if (cnpjEmUso(convenio.getCnpj(), null, clinicaId)) {
            throw cnpjDuplicado();
        }

        convenio.setId(null);
        convenio.setClinicaId(clinicaId);
        convenio.setAtivo(true);
        convenio.setTabelaValores(null);
        convenio.setTabelaVigenteDesde(null);
        convenio.setTabelaAlteradaPor(null);
        convenio.setTabelaAlteradaEm(null);
        convenio.setCreatedAt(LocalDateTime.now());
        convenio.setUpdatedAt(LocalDateTime.now());

        return salvar(convenio);
    }

    private boolean cnpjEmUso(String cnpj, String cnpjAtual, String clinicaId) {
        return cnpj != null && !cnpj.isBlank() && !cnpj.equals(cnpjAtual)
                && convenioRepository.findByCnpjAndClinicaId(cnpj, clinicaId).isPresent();
    }

    private ResponseStatusException cnpjDuplicado() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "CNPJ já cadastrado " + denominacaoService.atual().nesta() + ".");
    }

    private Convenio salvar(Convenio convenio) {
        try {
            return convenioRepository.save(convenio);
        } catch (DuplicateKeyException e) {
            throw cnpjDuplicado();
        }
    }

    public List<Convenio> listarTodos() {
        return convenioRepository.findByClinicaId(AuthContextHelper.currentClinicaId());
    }

    public Convenio buscarPorId(String id) {
        return convenioRepository
                .findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .filter(Convenio::getAtivo)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Convênio não encontrado."));
    }

    public Convenio atualizar(String id, Convenio dadosAtualizados) {
        FormatadorTexto.normalizar(dadosAtualizados);
        String clinicaId = AuthContextHelper.currentClinicaId();
        Convenio existente = convenioRepository.findByIdAndClinicaId(id, clinicaId)
                .filter(Convenio::getAtivo)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Convênio não encontrado."));

        if (cnpjEmUso(dadosAtualizados.getCnpj(), existente.getCnpj(), clinicaId)) {
            throw cnpjDuplicado();
        }

        existente.setNome(dadosAtualizados.getNome());
        existente.setCnpj(dadosAtualizados.getCnpj());
        existente.setRegistroANS(dadosAtualizados.getRegistroANS());
        existente.setTelefone(dadosAtualizados.getTelefone());
        existente.setEmail(dadosAtualizados.getEmail());
        existente.setWebsite(dadosAtualizados.getWebsite());
        existente.setNomeContato(dadosAtualizados.getNomeContato());
        existente.setEndereco(dadosAtualizados.getEndereco());
        existente.setTabelaDePrecos(dadosAtualizados.getTabelaDePrecos());
        existente.setCoberturas(dadosAtualizados.getCoberturas());
        existente.setPercentualCobertura(dadosAtualizados.getPercentualCobertura());
        existente.setCarenciaDias(dadosAtualizados.getCarenciaDias());
        existente.setPrazoRecebimentoDias(dadosAtualizados.getPrazoRecebimentoDias());
        existente.setDataInicioContrato(dadosAtualizados.getDataInicioContrato());
        existente.setDataFimContrato(dadosAtualizados.getDataFimContrato());
        existente.setLimiteConsultasMes(dadosAtualizados.getLimiteConsultasMes());
        existente.setObservacoes(dadosAtualizados.getObservacoes());
        existente.setUpdatedAt(LocalDateTime.now());

        return salvar(existente);
    }

    public void deletar(String id) {
        Convenio c = convenioRepository
                .findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .filter(Convenio::getAtivo)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Convênio não encontrado."));
        c.setAtivo(false);
        c.setUpdatedAt(LocalDateTime.now());
        convenioRepository.save(c);
    }

    // ───────────── tabela de preços (docs/contrato-tabela-convenio.md) ─────────────

    static final long MAX_VALOR = 10_000_000L;
    static final int MAX_TUSS = 20;
    static final String MSG_NAO_ENCONTRADO = "Convênio não encontrado.";
    static final String MSG_PROCEDIMENTO = "Selecione o procedimento.";
    static final String MSG_REPETIDO = "Já existe um valor para este procedimento na tabela.";
    static final String MSG_VALOR = "Informe um valor maior que zero e de até R$ 100.000,00.";
    static final String MSG_TUSS = "O código TUSS deve ter no máximo 20 caracteres.";
    static final String MSG_DATA = "Data inválida. Use o formato AAAA-MM-DD.";
    static final String MSG_MODO = "Modo de cópia inválido. Informe Preencher vazios ou Sobrescrever.";
    static final String MSG_SEM_ORIGEM = "Selecione o convênio de origem.";
    static final String MSG_MESMO = "Selecione um convênio diferente do atual.";
    static final String MSG_ORIGEM = "Convênio de origem não encontrado.";

    private enum ModoCopia { PREENCHER_VAZIOS, SOBRESCREVER }

    /** Substitui a tabela inteira; lista vazia apaga. */
    public Convenio alterarTabela(String id, AlterarTabela pedido) {
        Convenio c = ativo(id, AuthContextHelper.currentClinicaId(), MSG_NAO_ENCONTRADO);
        LocalDate vigente = vigencia(pedido);
        List<ItemTabelaConvenio> itens = itensValidados(pedido);
        return gravarTabela(c, itens, vigente);
    }

    /** Grava a tabela com autor e data e guarda a versão anterior se a vigência avançou (seção 9.2). */
    private Convenio gravarTabela(Convenio c, List<ItemTabelaConvenio> itens, LocalDate vigente) {
        HistoricoTabelaService.Atual anterior = new HistoricoTabelaService.Atual(c.getTabelaValores(), c.getTabelaVigenteDesde(),
                c.getTabelaAlteradaPor(), c.getTabelaAlteradaEm());
        LocalDateTime agora = LocalDateTime.now(com.example.demo.util.FusoBrasil.ZONA).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        // Proteção otimista: só grava se ninguém gravou a tabela depois da leitura
        org.springframework.data.mongodb.core.query.Update u = new org.springframework.data.mongodb.core.query.Update()
                .set("tabelaValores", itens)
                .set("tabelaAlteradaPor", AuthContextHelper.currentUser().getName())
                .set("tabelaAlteradaEm", agora)
                .set("updatedAt", agora);
        if (vigente == null) {
            u.unset("tabelaVigenteDesde");
        } else {
            u.set("tabelaVigenteDesde", vigente);
        }
        exigirSemConcorrencia(mongoTemplate.updateFirst(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("id").is(c.getId()).and("clinicaId").is(c.getClinicaId())
                        .and("tabelaAlteradaEm").is(c.getTabelaAlteradaEm())), u, Convenio.class));
        historicoTabelaService.arquivarSeNovaVigencia(c.getClinicaId(), c.getId(), anterior, vigente);
        return convenioRepository.findByIdAndClinicaId(c.getId(), c.getClinicaId()).orElseThrow();
    }

    /** Nenhum documento casou a condição de versão: outra pessoa gravou a tabela antes (409). */
    public static void exigirSemConcorrencia(com.mongodb.client.result.UpdateResult r) {
        if (r.getMatchedCount() == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_TABELA_ALTERADA);
        }
    }

    static final BigDecimal PERCENTUAL_MIN = BigDecimal.valueOf(-50);
    static final BigDecimal PERCENTUAL_MAX = BigDecimal.valueOf(100);
    public static final String MSG_PERCENTUAL = "Informe um percentual diferente de zero, entre -50% e 100%, com até 2 casas decimais.";
    public static final String MSG_ESPECIALIDADE = "Selecione a especialidade.";
    public static final String MSG_SEM_ESPECIALIDADE = "A tabela não tem procedimentos desta especialidade.";
    public static final String MSG_TABELA_VAZIA = "A tabela não tem valores para reajustar.";
    public static final String MSG_REAJUSTE_LIMITE = "O reajuste deixaria algum valor acima de R$ 100.000,00.";

    /** Itens reajustados, quantos valores mudaram e a vigência resultante. */
    public record ResultadoReajuste(List<ItemTabelaConvenio> itens, int alterados, LocalDate vigencia) {}

    /** Reajuste percentual de todos os itens ou de uma especialidade, ao centavo (metade para cima). */
    public static ResultadoReajuste reajustar(List<ItemTabelaConvenio> atuais, Reajuste pedido, LocalDate vigenteAtual) {
        BigDecimal p = pedido == null ? null : pedido.percentual();
        if (p == null || p.signum() == 0 || p.stripTrailingZeros().scale() > 2
                || p.compareTo(PERCENTUAL_MIN) < 0 || p.compareTo(PERCENTUAL_MAX) > 0) {
            throw new CampoInvalidoException("percentual", MSG_PERCENTUAL);
        }
        com.example.demo.enums.EspecialidadeEnum especialidade = null;
        if (pedido.especialidade() != null && !pedido.especialidade().isBlank()) {
            try {
                especialidade = com.example.demo.enums.EspecialidadeEnum.valueOf(pedido.especialidade().trim());
            } catch (IllegalArgumentException e) {
                throw new CampoInvalidoException("especialidade", MSG_ESPECIALIDADE);
            }
        }
        LocalDate vigencia = pedido.tabelaVigenteDesde() == null || pedido.tabelaVigenteDesde().isBlank()
                ? vigenteAtual : data(pedido.tabelaVigenteDesde());
        if (atuais == null || atuais.isEmpty()) {
            throw new CampoInvalidoException("percentual", MSG_TABELA_VAZIA);
        }
        BigDecimal fator = BigDecimal.ONE.add(p.movePointLeft(2));
        List<ItemTabelaConvenio> itens = new ArrayList<>();
        int noEscopo = 0;
        int alterados = 0;
        for (ItemTabelaConvenio i : atuais) {
            if (especialidade != null && i.getNomeProcedimento().getEspecialidade() != especialidade) {
                itens.add(i);
                continue;
            }
            noEscopo++;
            long novo = Math.max(1, BigDecimal.valueOf(i.getValorCentavos()).multiply(fator)
                    .setScale(0, java.math.RoundingMode.HALF_UP).longValueExact());
            if (novo > MAX_VALOR) {
                throw new CampoInvalidoException("percentual", MSG_REAJUSTE_LIMITE);
            }
            if (novo != i.getValorCentavos()) {
                alterados++;
            }
            itens.add(ItemTabelaConvenio.builder().nomeProcedimento(i.getNomeProcedimento()).valorCentavos(novo)
                    .codigoTuss(i.getCodigoTuss()).build());
        }
        if (noEscopo == 0) {
            throw new CampoInvalidoException("especialidade", MSG_SEM_ESPECIALIDADE);
        }
        return new ResultadoReajuste(itens, alterados, vigencia);
    }

    public com.example.demo.dto.ConvenioDTOs.ReajusteConvenio reajustarTabela(String id, Reajuste pedido) {
        Convenio c = ativo(id, AuthContextHelper.currentClinicaId(), MSG_NAO_ENCONTRADO);
        ResultadoReajuste r = reajustar(c.getTabelaValores(), pedido, c.getTabelaVigenteDesde());
        if (Boolean.TRUE.equals(pedido.simular())) {
            c.setTabelaValores(r.itens());
            c.setTabelaVigenteDesde(r.vigencia());
            return new com.example.demo.dto.ConvenioDTOs.ReajusteConvenio(r.alterados(), c);
        }
        return new com.example.demo.dto.ConvenioDTOs.ReajusteConvenio(r.alterados(), gravarTabela(c, r.itens(), r.vigencia()));
    }

    /** Também para convênio inativo, para consultar o histórico de um convênio encerrado. */
    public List<com.example.demo.dto.ConvenioDTOs.ResumoVersao> historico(String id) {
        Convenio c = daClinica(id);
        return historicoTabelaService.listar(c.getClinicaId(), c.getId());
    }

    public com.example.demo.dto.ConvenioDTOs.DetalheVersao versao(String id, String versaoId) {
        Convenio c = daClinica(id);
        return historicoTabelaService.detalhe(c.getClinicaId(), c.getId(), versaoId);
    }

    /** Vigência da tabela do pedido (nula remove); formato inválido é erro em {@code tabelaVigenteDesde}. */
    public static LocalDate vigencia(String texto) {
        return data(texto);
    }

    public static LocalDate vigencia(AlterarTabela pedido) {
        return data(pedido == null ? null : pedido.tabelaVigenteDesde());
    }

    /** Valida e normaliza os itens de uma tabela de preços (convênio ou particular), na ordem do catálogo. */
    public static List<ItemTabelaConvenio> itensValidados(AlterarTabela pedido) {
        List<ItemTabela> pedidos = pedido == null || pedido.itens() == null ? List.of() : pedido.itens();
        Map<NomeProcedimentoEnum, ItemTabelaConvenio> itens = new EnumMap<>(NomeProcedimentoEnum.class);
        for (int i = 0; i < pedidos.size(); i++) {
            ItemTabela item = pedidos.get(i);
            String campo = "itens[" + i + "].";
            NomeProcedimentoEnum nome = item == null ? null : nome(item.nomeProcedimento());
            if (nome == null) {
                throw new CampoInvalidoException(campo + "nomeProcedimento", MSG_PROCEDIMENTO);
            }
            if (itens.containsKey(nome)) {
                throw new CampoInvalidoException(campo + "nomeProcedimento", MSG_REPETIDO);
            }
            BigDecimal valor = item.valorCentavos();
            if (valor == null || valor.signum() <= 0 || valor.stripTrailingZeros().scale() > 0
                    || valor.compareTo(BigDecimal.valueOf(MAX_VALOR)) > 0) {
                throw new CampoInvalidoException(campo + "valorCentavos", MSG_VALOR);
            }
            String tuss = item.codigoTuss() == null || item.codigoTuss().isBlank() ? null : item.codigoTuss().trim();
            if (tuss != null && tuss.length() > MAX_TUSS) {
                throw new CampoInvalidoException(campo + "codigoTuss", MSG_TUSS);
            }
            itens.put(nome, ItemTabelaConvenio.builder().nomeProcedimento(nome).valorCentavos(valor.longValueExact()).codigoTuss(tuss).build());
        }
        return new ArrayList<>(itens.values());
    }

    /** Copia valor e código TUSS de outro convênio da clínica: só os vazios ou sobrescrevendo os iguais. */
    public Convenio copiarTabela(String id, CopiarTabela pedido) {
        String clinicaId = AuthContextHelper.currentClinicaId();
        Convenio destino = ativo(id, clinicaId, MSG_NAO_ENCONTRADO);
        String origemId = pedido == null || pedido.convenioOrigemId() == null || pedido.convenioOrigemId().isBlank()
                ? null : pedido.convenioOrigemId().trim();
        ModoCopia modo;
        try {
            modo = pedido == null || pedido.modo() == null ? null : ModoCopia.valueOf(pedido.modo().trim());
        } catch (IllegalArgumentException e) {
            modo = null;
        }
        if (modo == null) {
            throw new CampoInvalidoException("modo", MSG_MODO);
        }
        if (origemId == null) {
            throw new CampoInvalidoException("convenioOrigemId", MSG_SEM_ORIGEM);
        }
        if (origemId.equals(destino.getId())) {
            throw new CampoInvalidoException("convenioOrigemId", MSG_MESMO);
        }
        Convenio origem = ativo(origemId, clinicaId, MSG_ORIGEM);
        Map<NomeProcedimentoEnum, ItemTabelaConvenio> itens = new EnumMap<>(NomeProcedimentoEnum.class);
        destino.getTabelaValores().forEach(i -> itens.put(i.getNomeProcedimento(), i));
        for (ItemTabelaConvenio i : origem.getTabelaValores()) {
            if (modo == ModoCopia.SOBRESCREVER || !itens.containsKey(i.getNomeProcedimento())) {
                itens.put(i.getNomeProcedimento(), ItemTabelaConvenio.builder().nomeProcedimento(i.getNomeProcedimento())
                        .valorCentavos(i.getValorCentavos()).codigoTuss(i.getCodigoTuss()).build());
            }
        }
        LocalDate vigente = pedido.tabelaVigenteDesde() == null || pedido.tabelaVigenteDesde().isBlank()
                ? destino.getTabelaVigenteDesde() : data(pedido.tabelaVigenteDesde());
        return gravarTabela(destino, new ArrayList<>(itens.values()), vigente);
    }

    private Convenio daClinica(String id) {
        return convenioRepository.findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NAO_ENCONTRADO));
    }

    private Convenio ativo(String id, String clinicaId, String mensagem) {
        return convenioRepository.findByIdAndClinicaId(id, clinicaId)
                .filter(c -> Boolean.TRUE.equals(c.getAtivo()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, mensagem));
    }

    private static NomeProcedimentoEnum nome(String texto) {
        try {
            return texto == null || texto.isBlank() ? null : NomeProcedimentoEnum.valueOf(texto.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static LocalDate data(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(texto.trim());
        } catch (DateTimeParseException e) {
            throw new CampoInvalidoException("tabelaVigenteDesde", MSG_DATA);
        }
    }

    public Convenio reativar(String id) {
        Convenio c = convenioRepository
                .findByIdAndClinicaId(id, AuthContextHelper.currentClinicaId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Convênio não encontrado."));
        c.setAtivo(true);
        c.setUpdatedAt(LocalDateTime.now());
        return convenioRepository.save(c);
    }
}
