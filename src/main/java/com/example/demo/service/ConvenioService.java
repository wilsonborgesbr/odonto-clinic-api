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
    private ConvenioRepository convenioRepository;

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
        convenio.setCreatedAt(LocalDateTime.now());
        convenio.setUpdatedAt(LocalDateTime.now());

        return salvar(convenio);
    }

    private boolean cnpjEmUso(String cnpj, String cnpjAtual, String clinicaId) {
        return cnpj != null && !cnpj.isBlank() && !cnpj.equals(cnpjAtual)
                && convenioRepository.findByCnpjAndClinicaId(cnpj, clinicaId).isPresent();
    }

    private ResponseStatusException cnpjDuplicado() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "CNPJ já cadastrado nesta clínica.");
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
        c.setTabelaValores(itensValidados(pedido));
        c.setTabelaVigenteDesde(vigente);
        c.setUpdatedAt(LocalDateTime.now());
        return convenioRepository.save(c);
    }

    /** Vigência da tabela do pedido (nula remove); formato inválido é erro em {@code tabelaVigenteDesde}. */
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
        destino.setTabelaValores(new ArrayList<>(itens.values()));
        destino.setUpdatedAt(LocalDateTime.now());
        return convenioRepository.save(destino);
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
