package com.example.demo.model;

import com.example.demo.enums.EspecialidadeEnum;
import com.example.demo.enums.OrigemPercentualEnum;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.example.demo.enums.FaceDenteEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.RegiaoEnum;
import com.example.demo.enums.StatusProcedimentoEnum;
import com.example.demo.enums.TipoPagamentoProcedimentoEnum;
import com.example.demo.util.DenteFdi;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "procedimentos")
public class Procedimento {

    @Id
    private String id;

    @Indexed
    private String clinicaId;

    @Indexed
    private String pacienteId;

    /** Vínculo opcional a um odontograma específico da paciente. */
    @Indexed
    private String odontogramaId;

    private NomeProcedimentoEnum nomeProcedimento;
    private String descricao;

    /** Notação FDI quando preenchido; dados legados podem ter outro formato até serem regravados. */
    @Pattern(regexp = DenteFdi.REGEX_OPCIONAL, message = DenteFdi.MENSAGEM)
    private String dente;

    /** Faces do dente tratadas no procedimento. Documentos antigos não têm o campo: valem como lista vazia. */
    private List<FaceDenteEnum> faces;

    private RegiaoEnum regiao;
    private StatusProcedimentoEnum status;
    private LocalDate dataRealizacao;
    private Double valor;
    private TipoPagamentoProcedimentoEnum tipoPagamento;
    /** Forma de pagamento prevista no orçamento; vai para as contas a receber geradas. Sem ela, as contas saem em DINHEIRO. */
    private FormaPagamentoEnum formaPagamento;
    private Integer numeroParcelas;
    private LocalDate dataPrimeiroPagamento;
    private Integer numeroDeSessoes;
    private Integer sessaoAtual;
    private String observacoesTecnicas;
    /** Dentista que executa o procedimento. Nasce com o dentista do agendamento; antigos podem não ter. */
    private String dentistaId;
    /** Convênio que paga o procedimento; vazio é particular. Com convênio, não gera conta a receber ao paciente. */
    private String convenioId;
    /**
     * Retrato do percentual padrão do dentista quando o procedimento ganhou (ou trocou de) dentista. Fora de
     * /api/procedimentos: lê-se e muda-se pelas rotas de comissão do relatório.
     */
    @JsonIgnore
    private Double percentualComissaoAplicado;
    /** De onde veio o retrato do percentual; nulo nos retratos anteriores às regras. */
    @JsonIgnore
    private OrigemPercentualEnum origemPercentualComissao;
    /** Retrato do valor fixo de comissão, em centavos; exclui o percentual (só um dos dois fica preenchido). */
    @JsonIgnore
    private Long valorFixoComissaoCentavos;

    /** Do orçamento aprovado que criou ou assumiu o procedimento (docs/plano-orcamento-paciente.md). Só leitura. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String orcamentoId;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Integer orcamentoNumero;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private LocalDateTime aprovadoEm;

    /** A especialidade fixa do procedimento (só leitura; nula sem nome). */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public EspecialidadeEnum getEspecialidade() {
        return nomeProcedimento == null ? null : nomeProcedimento.getEspecialidade();
    }

    /**
     * Trava curta da geração de contas a receber (ProcedimentoService). Mapeada para sobreviver ao save() da edição, que
     * regrava o documento inteiro; fora da API.
     */
    @JsonIgnore
    private LocalDateTime geracaoContasReceberEm;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public List<FaceDenteEnum> getFaces() {
        return faces == null ? List.of() : faces;
    }

    /** Sem repetidas nem nulas, preservando a ordem. */
    public void setFaces(List<FaceDenteEnum> faces) {
        this.faces = faces == null
                ? null
                : new ArrayList<>(new LinkedHashSet<>(faces.stream().filter(Objects::nonNull).toList()));
    }

    /** O valor bruto: {@code null} quando o campo não foi informado (diferente de lista vazia). */
    public List<FaceDenteEnum> facesInformadas() {
        return faces;
    }
}
