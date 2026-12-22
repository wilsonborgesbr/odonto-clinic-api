package com.example.demo.armazenamento;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.core.exception.SdkClientException;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Armazenamento de arquivos: pasta local e R2 (cliente S3 simulado; o R2 real só no plano de produção). */
class ArmazenamentoArquivosTest {

    private static final String CHAVE = "clinicas/c1/pacientes/p1/foto";
    private static final byte[] DADOS = {1, 2, 3};

    @Test
    void local_GravaLeSubstituiEApaga(@TempDir Path pasta) throws Exception {
        ArmazenamentoLocal local = new ArmazenamentoLocal(pasta.toString());
        assertTrue(local.ler(CHAVE).isEmpty());
        local.gravar(CHAVE, DADOS, "image/png");
        local.gravar(CHAVE, new byte[] {9}, "image/webp");
        var lido = local.ler(CHAVE).orElseThrow();
        assertArrayEquals(new byte[] {9}, lido.dados());
        assertEquals("image/webp", lido.tipo());
        assertArrayEquals(new byte[] {9}, Files.readAllBytes(pasta.resolve(CHAVE)));
        local.apagar(CHAVE);
        local.apagar(CHAVE);
        assertTrue(local.ler(CHAVE).isEmpty());
        assertFalse(Files.exists(pasta.resolve(CHAVE + ".tipo")));
    }

    @Test
    void chaveQueSairiaDaPastaOuDoPrefixo_Recusada(@TempDir Path pasta) {
        ArmazenamentoLocal local = new ArmazenamentoLocal(pasta.toString());
        for (String ruim : new String[] {"../fora", "clinicas/../../x", "/abs", "a//b", "a/./b", "a\\b", "", null}) {
            assertThrows(IllegalArgumentException.class, () -> local.gravar(ruim, DADOS, "image/png"), String.valueOf(ruim));
        }
        S3Client s3 = mock(S3Client.class);
        assertThrows(IllegalArgumentException.class, () -> new ArmazenamentoR2(s3, "b").apagar("../x"));
        verifyNoInteractions(s3);
    }

    @Test
    void r2_UsaBucketChaveETipo() throws Exception {
        S3Client s3 = mock(S3Client.class);
        ArmazenamentoR2 r2 = new ArmazenamentoR2(s3, "bokka-arquivos");

        r2.gravar(CHAVE, DADOS, "image/jpeg");
        ArgumentCaptor<PutObjectRequest> put = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> corpo = ArgumentCaptor.forClass(RequestBody.class);
        verify(s3).putObject(put.capture(), corpo.capture());
        assertEquals("bokka-arquivos", put.getValue().bucket());
        assertEquals(CHAVE, put.getValue().key());
        assertEquals("image/jpeg", put.getValue().contentType());
        assertArrayEquals(DADOS, corpo.getValue().contentStreamProvider().newStream().readAllBytes());

        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(
                ResponseBytes.fromByteArray(GetObjectResponse.builder().contentType("image/jpeg").build(), DADOS));
        var lido = r2.ler(CHAVE).orElseThrow();
        assertArrayEquals(DADOS, lido.dados());
        assertEquals("image/jpeg", lido.tipo());

        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().build());
        assertTrue(r2.ler(CHAVE).isEmpty());

        r2.apagar(CHAVE);
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(del.capture());
        assertEquals("bokka-arquivos", del.getValue().bucket());
        assertEquals(CHAVE, del.getValue().key());
    }

    @Test
    void r2_FalhaDoServicoVira503FormalSemVazarChaves() {
        S3Client s3 = mock(S3Client.class);
        ArmazenamentoR2 r2 = new ArmazenamentoR2(s3, "bokka-arquivos");
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(S3Exception.builder().statusCode(500).message("falha interna").build());
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("sem rede"));
        when(s3.deleteObject(any(DeleteObjectRequest.class))).thenThrow(S3Exception.builder().statusCode(403).build());

        for (org.junit.jupiter.api.function.Executable chamada : new org.junit.jupiter.api.function.Executable[] {
                () -> r2.gravar(CHAVE, DADOS, "image/png"), () -> r2.ler(CHAVE), () -> r2.apagar(CHAVE)}) {
            ResponseStatusException e = assertThrows(ResponseStatusException.class, chamada);
            assertEquals(503, e.getStatusCode().value());
            assertEquals("Não foi possível acessar o armazenamento de fotos. Tente novamente em instantes.", e.getReason());
            assertNull(e.getCause(), "a exceção do SDK não segue adiante");
        }
        r2.fechar();
        verify(s3).close();
    }

    @Test
    void r2_TipoDoObjetoNuloOuInvalido_UsaAAssinaturaDoArquivo() {
        S3Client s3 = mock(S3Client.class);
        ArmazenamentoR2 r2 = new ArmazenamentoR2(s3, "b");
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), jpeg))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().contentType("image/png").build(), jpeg))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().contentType("text/html").build(), DADOS))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().contentType("isto não é tipo").build(), DADOS));
        assertEquals("image/jpeg", r2.ler(CHAVE).orElseThrow().tipo());
        assertEquals("image/jpeg", r2.ler(CHAVE).orElseThrow().tipo(), "vale a assinatura, não o metadado");
        assertEquals("application/octet-stream", r2.ler(CHAVE).orElseThrow().tipo());
        assertEquals("application/octet-stream", r2.ler(CHAVE).orElseThrow().tipo());
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void r2_ClienteRealSemServico_503RapidoELogSemChaves(org.springframework.boot.test.system.CapturedOutput saida) {
        ArmazenamentoR2 r2 = new ArmazenamentoR2("http://127.0.0.1:9", "bokka-arquivos", "CHAVE-DE-ACESSO-XYZ", "SEGREDO-NAO-LOGAR-123");
        long inicio = System.nanoTime();
        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> r2.gravar(CHAVE, DADOS, "image/png"));
        assertEquals(503, e.getStatusCode().value());
        assertTrue(java.time.Duration.ofNanos(System.nanoTime() - inicio).toSeconds() < 30, "timeouts curtos e poucas tentativas");
        r2.fechar();
        assertTrue(saida.getAll().contains("Armazenamento R2 indisponível ao gravar"));
        assertFalse(saida.getAll().contains("SEGREDO-NAO-LOGAR-123"));
        assertFalse(saida.getAll().contains("CHAVE-DE-ACESSO-XYZ"));
    }

    @Test
    void local_SemArquivoDeTipo_UsaAAssinatura(@TempDir Path pasta) throws Exception {
        ArmazenamentoLocal local = new ArmazenamentoLocal(pasta.toString());
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};
        local.gravar(CHAVE, jpeg, "image/png");
        assertEquals("image/jpeg", local.ler(CHAVE).orElseThrow().tipo());
        Files.delete(pasta.resolve(CHAVE + ".tipo"));
        assertEquals("image/jpeg", local.ler(CHAVE).orElseThrow().tipo());
        try (var arquivos = Files.list(pasta.resolve(CHAVE).getParent())) {
            assertEquals(1, arquivos.count(), "nenhum temporário deixado na pasta");
        }
    }

    @Test
    void r2_ConfiguracaoIncompleta_NaoSobeECitaSoONome() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new ArmazenamentoR2("https://x.r2.cloudflarestorage.com", "", "CHAVE-XYZ", ""));
        assertEquals("Configuração do R2 incompleta: BOKKA_R2_BUCKET, BOKKA_R2_SECRET_KEY", e.getMessage());
    }
}
