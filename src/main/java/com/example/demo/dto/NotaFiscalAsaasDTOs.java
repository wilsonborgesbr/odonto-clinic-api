package com.example.demo.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Contratos da NFS-e pelo Asaas da clínica (docs/contrato-asaas-nfse.md). Não existe campo para certificado, senha
 * ou token da prefeitura: isso fica só no painel do Asaas.
 */
public final class NotaFiscalAsaasDTOs {

    private NotaFiscalAsaasDTOs() {}

    /** Padrões de emissão. Alíquotas em percentual; vazias (exceto ISS) valem 0. */
    public record PadroesFiscaisRequest(
            @Size(max = 40, message = "Identificador do serviço municipal inválido.")
            @Pattern(regexp = "[A-Za-z0-9_-]*", message = "Identificador do serviço municipal inválido.")
            String servicoMunicipalId,

            @Size(max = 30, message = "O código do serviço municipal pode ter no máximo 30 caracteres.")
            @Pattern(regexp = "[A-Za-z0-9./-]*", message = "Use apenas letras, números, ponto, barra e hífen no código do serviço.")
            String servicoMunicipalCodigo,

            @NotBlank(message = "Informe o nome do serviço municipal.")
            @Size(max = 300, message = "O nome do serviço municipal pode ter no máximo 300 caracteres.")
            String servicoMunicipalNome,

            @NotNull(message = "Informe a alíquota de ISS.")
            @DecimalMin(value = "0", message = "A alíquota de ISS não pode ser negativa.")
            @DecimalMax(value = "5", message = "A alíquota de ISS não pode passar de 5%.")
            @Digits(integer = 3, fraction = 4, message = "Use até 4 casas decimais na alíquota de ISS.")
            BigDecimal iss,

            @DecimalMin(value = "0", message = "A alíquota de PIS não pode ser negativa.")
            @DecimalMax(value = "100", message = "A alíquota de PIS não pode passar de 100%.")
            @Digits(integer = 3, fraction = 4, message = "Use até 4 casas decimais na alíquota de PIS.")
            BigDecimal pis,

            @DecimalMin(value = "0", message = "A alíquota de COFINS não pode ser negativa.")
            @DecimalMax(value = "100", message = "A alíquota de COFINS não pode passar de 100%.")
            @Digits(integer = 3, fraction = 4, message = "Use até 4 casas decimais na alíquota de COFINS.")
            BigDecimal cofins,

            @DecimalMin(value = "0", message = "A alíquota de CSLL não pode ser negativa.")
            @DecimalMax(value = "100", message = "A alíquota de CSLL não pode passar de 100%.")
            @Digits(integer = 3, fraction = 4, message = "Use até 4 casas decimais na alíquota de CSLL.")
            BigDecimal csll,

            @DecimalMin(value = "0", message = "A alíquota de INSS não pode ser negativa.")
            @DecimalMax(value = "100", message = "A alíquota de INSS não pode passar de 100%.")
            @Digits(integer = 3, fraction = 4, message = "Use até 4 casas decimais na alíquota de INSS.")
            BigDecimal inss,

            @DecimalMin(value = "0", message = "A alíquota de IR não pode ser negativa.")
            @DecimalMax(value = "100", message = "A alíquota de IR não pode passar de 100%.")
            @Digits(integer = 3, fraction = 4, message = "Use até 4 casas decimais na alíquota de IR.")
            BigDecimal ir,

            @NotNull(message = "Informe se o ISS é retido pelo tomador.")
            Boolean reterIss,

            @Size(max = 500, message = "A descrição padrão pode ter no máximo 500 caracteres.")
            String descricaoPadrao) {}

    public record PadroesFiscaisResponse(
            String servicoMunicipalId,
            String servicoMunicipalCodigo,
            String servicoMunicipalNome,
            BigDecimal iss,
            BigDecimal pis,
            BigDecimal cofins,
            BigDecimal csll,
            BigDecimal inss,
            BigDecimal ir,
            Boolean reterIss,
            String descricaoPadrao,
            Boolean suportaCancelamento,
            String atualizadoPorNome,
            LocalDateTime atualizadoEm) {}

    /**
     * Situação fiscal lida no Asaas agora (campos nulos = não deu para saber) e os padrões guardados no Bokka.
     * {@code aviso} traz o que o dono precisa fazer, quando há. {@code contaPessoaJuridica}: {@code false} quando o Asaas
     * respondeu {@code invalid_person_type} (conta de pessoa física, que não emite NFS-e); {@code true} quando as opções
     * municipais responderam (só existem para pessoa jurídica); nulo quando não deu para saber.
     */
    public record SituacaoFiscalResponse(
            boolean asaasConectado,
            boolean asaasRespondeu,
            Boolean contaPessoaJuridica,
            Boolean municipioIntegrado,
            Boolean dadosFiscaisConfigurados,
            Boolean credencialPrefeituraEnviada,
            String tipoAutenticacao,
            Boolean suportaCancelamento,
            Boolean simplesNacional,
            String regimeSimplesNacional,
            String ajudaCodigoServico,
            PadroesFiscaisResponse padroes,
            boolean aptaParaEmitir,
            String aviso) {}

    // ───────────── notas (Fase 2) ─────────────

    /**
     * Emitir a NFS-e de uma conta a receber. Sem {@code valor}, vale o total recebido (nunca mais que isso); sem
     * {@code descricao}, a descrição padrão da clínica.
     */
    public record EmitirNotaRequest(
            @NotBlank(message = "Informe a conta a receber.")
            String contaReceberId,

            @DecimalMin(value = "0.01", message = "O valor da nota deve ser maior que zero.")
            @Digits(integer = 10, fraction = 2, message = "Use até 2 casas decimais no valor da nota.")
            BigDecimal valor,

            @Size(max = 500, message = "A descrição pode ter no máximo 500 caracteres.")
            String descricao) {}

    /** {@code alertaMensagem}: pagamento estornado ou contestado depois da nota; a clínica decide se cancela. */
    public record NotaFiscalResponse(
            String id,
            String contaReceberId,
            String pacienteId,
            com.example.demo.enums.OrigemNotaFiscalAsaasEnum origem,
            com.example.demo.enums.StatusNotaFiscalAsaasEnum status,
            BigDecimal valor,
            java.time.LocalDate dataCompetencia,
            String descricao,
            String numero,
            String codigoVerificacao,
            String rpsSerie,
            String rpsNumero,
            String pdfUrl,
            String xmlUrl,
            String mensagemPrefeitura,
            boolean podeCancelar,
            String alerta,
            String alertaMensagem,
            String emitidaPorNome,
            LocalDateTime emitidaEm,
            String canceladaPorNome,
            LocalDateTime canceladaEm,
            LocalDateTime atualizadaEm,
            String aviso) {}

    /**
     * Notas da conta (mais recente primeiro) e a prévia da próxima: valor recebido que pode ir para a nota, a origem e,
     * quando não dá para emitir, o motivo. {@code aptaParaEmitir}: a clínica está apta no Asaas (nulo quando não deu para
     * confirmar), com {@code avisoEmissao} curto para quem não é gestor, sem dados da configuração. Os dois só vêm quando
     * a conta pode emitir (sem bloqueio e sem nota ativa); nos demais casos, nulos. {@code descricaoPadrao}: a descrição
     * que vai na nota se o usuário não digitar outra.
     */
    public record NotasDaContaResponse(
            String contaReceberId,
            BigDecimal valorRecebido,
            com.example.demo.enums.OrigemNotaFiscalAsaasEnum origem,
            String bloqueio,
            Boolean aptaParaEmitir,
            String avisoEmissao,
            String descricaoPadrao,
            List<NotaFiscalResponse> notas) {}

    public record PaginaNotasResponse(List<NotaFiscalResponse> notas, long total, int pagina, int tamanho) {}

    public record ServicoMunicipalResponse(String id, String descricao, BigDecimal aliquotaIss) {}

    /** {@code listaDisponivel: false}: a conta não tem lista (Portal Nacional); código e nome são informados à mão. */
    public record ServicosMunicipaisResponse(
            List<ServicoMunicipalResponse> servicos,
            boolean temMais,
            int total,
            int pagina,
            int tamanho,
            boolean listaDisponivel,
            String orientacao) {}
}
