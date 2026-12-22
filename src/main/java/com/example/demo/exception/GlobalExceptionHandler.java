package com.example.demo.exception;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    static final String MSG_INTERNO = "Erro interno. Tente novamente.";
    static final String MSG_DADOS_INVALIDOS = "Dados inválidos. Confira os campos e tente novamente.";

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErroPadrao> handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> mensagens = new HashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            mensagens.put(fieldError.getField(), fieldError.getDefaultMessage());
        }

        ErroPadrao erro = new ErroPadrao(
                LocalDateTime.now(),
                HttpStatus.BAD_REQUEST.value(),
                "Erro de Validação",
                mensagens,
                request.getRequestURI()
        );

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(erro);
    }

    @ExceptionHandler(CampoInvalidoException.class)
    public ResponseEntity<ErroPadrao> handleCampoInvalido(CampoInvalidoException ex, HttpServletRequest request) {
        ErroPadrao erro = new ErroPadrao(
                LocalDateTime.now(),
                HttpStatus.BAD_REQUEST.value(),
                "Erro de Validação",
                Map.of(ex.getCampo(), ex.getReason()),
                request.getRequestURI()
        );

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(erro);
    }

    /** Upload acima do limite do servidor (só o logotipo envia arquivo): mesmo erro de campo do limite de 500 KB. */
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ErroPadrao> handleUploadGrande(org.springframework.web.multipart.MaxUploadSizeExceededException ex,
                                                         HttpServletRequest request) {
        String mensagem = request.getRequestURI().endsWith("/foto") ? com.example.demo.service.FotoUsuarioService.MSG_TAMANHO
                : com.example.demo.service.LogoClinicaService.MSG_TAMANHO;
        return handleCampoInvalido(new CampoInvalidoException("arquivo", mensagem), request);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErroPadrao> handleResponseStatus(ResponseStatusException ex, HttpServletRequest request) {
        String nomeErro = "Erro na Requisição";
        try {
            nomeErro = HttpStatus.valueOf(ex.getStatusCode().value()).getReasonPhrase();
        } catch (Exception e) {
            nomeErro = ex.getStatusCode().toString();
        }

        ErroPadrao erro = new ErroPadrao(
                LocalDateTime.now(),
                ex.getStatusCode().value(),
                nomeErro,
                ex.getReason(),
                request.getRequestURI()
        );

        return ResponseEntity.status(ex.getStatusCode()).body(erro);
    }

    /** Fora do plano: mesma resposta 403 de sempre, mais o {@code codigo} estável para o frontend não depender do texto. */
    @ExceptionHandler(ForaDoPlanoException.class)
    public ResponseEntity<ErroPadrao> handleForaDoPlano(ForaDoPlanoException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ErroPadrao(LocalDateTime.now(), HttpStatus.FORBIDDEN.value(),
                HttpStatus.FORBIDDEN.getReasonPhrase(), ex.getReason(), request.getRequestURI(), ForaDoPlanoException.CODIGO));
    }

    /** A mensagem do Mongo traz coleção, índice e os valores: nunca vai para a resposta. */
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ErroPadrao> handleDuplicateKey(DuplicateKeyException ex, HttpServletRequest request) {
        ErroPadrao erro = new ErroPadrao(
                LocalDateTime.now(),
                HttpStatus.BAD_REQUEST.value(),
                "Erro na Requisição",
                "Já existe um cadastro com esses dados.",
                request.getRequestURI()
        );

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(erro);
    }

    /** Erro de quem chamou (JSON quebrado, tipo errado, campo de ordenação inexistente): a mensagem do Spring é técnica. */
    @ExceptionHandler({HttpMessageNotReadableException.class, TypeMismatchException.class, PropertyReferenceException.class})
    public ResponseEntity<ErroPadrao> handleDadosInvalidos(RuntimeException ex, HttpServletRequest request) {
        log.warn("Requisição inválida em {} {}: {}", request.getMethod(), request.getRequestURI(), ex.getClass().getSimpleName());
        return resposta(HttpStatus.BAD_REQUEST, MSG_DADOS_INVALIDOS, request);
    }

    /** O que não foi tratado em outro lugar é falha do servidor: o detalhe vai só para o log. */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ErroPadrao> handleRuntime(RuntimeException ex, HttpServletRequest request) {
        if (ex instanceof ErrorResponse erroDoSpring && erroDoSpring.getStatusCode().is4xxClientError()) {
            log.warn("Requisição recusada em {} {}: {}", request.getMethod(), request.getRequestURI(), ex.getClass().getSimpleName());
            return resposta(HttpStatus.valueOf(erroDoSpring.getStatusCode().value()), MSG_DADOS_INVALIDOS, request);
        }
        log.error("Erro inesperado em {} {}", request.getMethod(), request.getRequestURI(), ex);
        return resposta(HttpStatus.INTERNAL_SERVER_ERROR, MSG_INTERNO, request);
    }

    private static ResponseEntity<ErroPadrao> resposta(HttpStatus status, String mensagem, HttpServletRequest request) {
        return ResponseEntity.status(status)
                .body(new ErroPadrao(LocalDateTime.now(), status.value(), status.getReasonPhrase(), mensagem, request.getRequestURI()));
    }

    /** Resposta padrão de erro. {@code codigo} só aparece quando há um código estável (ex.: FORA_DO_PLANO). */
    public record ErroPadrao(
            LocalDateTime timestamp,
            int status,
            String erro,
            Object mensagem,
            String path,
            @JsonInclude(JsonInclude.Include.NON_NULL) String codigo
    ) {
        public ErroPadrao(LocalDateTime timestamp, int status, String erro, Object mensagem, String path) {
            this(timestamp, status, erro, mensagem, path, null);
        }
    }
}
