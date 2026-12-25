package com.example.demo.model;

import com.example.demo.enums.EventoOrcamentoEnum;
import com.example.demo.enums.FaceDenteEnum;
import com.example.demo.enums.FormaPagamentoEnum;
import com.example.demo.enums.MotivoRecusaOrcamentoEnum;
import com.example.demo.enums.NomeProcedimentoEnum;
import com.example.demo.enums.RegiaoEnum;
import com.example.demo.enums.StatusOrcamentoEnum;
import com.example.demo.enums.TipoDescontoEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Uma versão de um orçamento do paciente (docs/plano-orcamento-paciente.md). Valores em centavos. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "orcamentos")
public class Orcamento {

    @Id
    private String id;
    private String clinicaId;
    private String pacienteId;
    private Integer numero;
    private Integer versao;
    @Version
    private Long revisao;
    private StatusOrcamentoEnum status;

    @Builder.Default
    private List<Item> itens = new ArrayList<>();
    private TipoDescontoEnum descontoTipo;
    private Long descontoValor;
    private Autor descontoPor;
    private long subtotalCentavos;
    private long descontoCentavos;
    private long totalCentavos;
    private long totalConvenioCentavos;
    private Pagamento pagamento;
    /** Último dia válido, inclusive. */
    private LocalDate validade;
    private LocalDate previsaoInicio;
    private LocalDate previsaoTermino;
    private String observacoes;
    /** Se o CNPJ ou CPF do estabelecimento sai no PDF. Vazio vale visível. */
    private Boolean exibirDocumentoClinica;

    private Retrato retrato;
    private LocalDateTime enviadoEm;
    private String sucessorId;
    /** A versão anterior (mesmo número) ou o orçamento copiado (outro número). */
    private String origemId;
    /** Na cópia só dos itens não aprovados: a aprovação que a originou. Só vale enquanto ela for a mesma. */
    private String restanteDaAprovacaoId;
    private AprovacaoOrcamento aprovacao;
    private Resposta resposta;
    @Builder.Default
    private List<Evento> historico = new ArrayList<>();

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @Data
    @Builder(toBuilder = true)
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private String id;
        private NomeProcedimentoEnum nomeProcedimento;
        private String descricao;
        private String dente;
        private List<FaceDenteEnum> faces;
        private RegiaoEnum regiao;
        private String dentistaId;
        private String convenioId;
        private long valorCentavos;
        private long descontoCentavos;
        private long liquidoCentavos;
        private String procedimentoOrigemId;
        private Boolean aprovado;
        private String procedimentoId;
        // Retrato do envio, para o PDF não mudar depois
        private String procedimentoRotulo;
        private String dentistaNome;
        private String dentistaCro;
        private String convenioNome;
    }

    @Data
    @Builder(toBuilder = true)
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Pagamento {
        private Long entradaCentavos;
        private LocalDate vencimentoEntrada;
        private Integer numeroParcelas;
        private LocalDate primeiroVencimento;
        private FormaPagamentoEnum formaPagamento;
    }

    /** Quem fez e quando. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Autor {
        private String usuarioId;
        private String nome;
        private LocalDateTime em;
    }

    /** Sem CPF nem telefone do paciente. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Retrato {
        private String pacienteNome;
        private String clinicaNome;
        private String clinicaDocumento;
        private String clinicaTelefone;
        private String clinicaEmail;
        private Endereco clinicaEndereco;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Resposta {
        private LocalDate data;
        private MotivoRecusaOrcamentoEnum motivo;
        private String anotacao;
        private Autor por;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Evento {
        private EventoOrcamentoEnum evento;
        private Autor por;
        /** Só no envio: o desconto concedido e por quem. */
        private TipoDescontoEnum descontoTipo;
        private Long descontoValor;
        private Autor descontoPor;
        /** Só na aprovação e na correção: o total; na correção, também quem tinha aprovado. */
        private Long totalCentavos;
        private Autor aprovadoPor;

        public Evento(EventoOrcamentoEnum evento, Autor por, TipoDescontoEnum descontoTipo, Long descontoValor, Autor descontoPor) {
            this.evento = evento;
            this.por = por;
            this.descontoTipo = descontoTipo;
            this.descontoValor = descontoValor;
            this.descontoPor = descontoPor;
        }
    }
}
