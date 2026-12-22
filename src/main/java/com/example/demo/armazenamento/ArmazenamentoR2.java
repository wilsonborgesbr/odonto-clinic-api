package com.example.demo.armazenamento;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Cloudflare R2 (ou outro serviço compatível com S3), ativado só com bokka.arquivos.tipo=r2.
 * Endpoint, bucket e chaves vêm de variáveis de ambiente; as chaves nunca são registradas em log.
 * Falha do serviço vira 503 com mensagem formal; o log registra só a operação e o tipo do erro.
 */
@Component
@ConditionalOnProperty(name = "bokka.arquivos.tipo", havingValue = "r2")
public class ArmazenamentoR2 implements ArmazenamentoArquivos {

    static final String MSG_INDISPONIVEL = "Não foi possível acessar o armazenamento de fotos. Tente novamente em instantes.";
    private static final Logger log = LoggerFactory.getLogger(ArmazenamentoR2.class);

    private final S3Client s3;
    private final String bucket;

    @Autowired
    public ArmazenamentoR2(@Value("${bokka.arquivos.r2.endpoint}") String endpoint,
                           @Value("${bokka.arquivos.r2.bucket}") String bucket,
                           @Value("${bokka.arquivos.r2.access-key}") String accessKey,
                           @Value("${bokka.arquivos.r2.secret-key}") String secretKey) {
        this(cliente(endpoint, bucket, accessKey, secretKey), bucket);
    }

    private static S3Client cliente(String endpoint, String bucket, String accessKey, String secretKey) {
        var faltando = new java.util.ArrayList<String>();
        if (endpoint == null || endpoint.isBlank()) faltando.add("BOKKA_R2_ENDPOINT");
        if (bucket == null || bucket.isBlank()) faltando.add("BOKKA_R2_BUCKET");
        if (accessKey == null || accessKey.isBlank()) faltando.add("BOKKA_R2_ACCESS_KEY");
        if (secretKey == null || secretKey.isBlank()) faltando.add("BOKKA_R2_SECRET_KEY");
        if (!faltando.isEmpty()) {
            throw new IllegalStateException("Configuração do R2 incompleta: " + String.join(", ", faltando));
        }
        return S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of("auto"))
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .httpClient(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(5))
                        .socketTimeout(Duration.ofSeconds(10))
                        .build())
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .retryStrategy(AwsRetryStrategy.standardRetryStrategy().toBuilder().maxAttempts(2).build())
                        .apiCallTimeout(Duration.ofSeconds(25))
                        .build())
                .build();
    }

    ArmazenamentoR2(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @PreDestroy
    void fechar() {
        s3.close();
    }

    @Override
    public void gravar(String chave, byte[] dados, String tipo) {
        String k = ArmazenamentoArquivos.exigirChaveValida(chave);
        executar("gravar", () -> s3.putObject(PutObjectRequest.builder().bucket(bucket).key(k).contentType(tipo).build(),
                RequestBody.fromBytes(dados)));
    }

    @Override
    public Optional<Arquivo> ler(String chave) {
        String k = ArmazenamentoArquivos.exigirChaveValida(chave);
        return executar("ler", () -> {
            try {
                ResponseBytes<GetObjectResponse> r = s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(k).build());
                byte[] dados = r.asByteArray();
                return Optional.of(new Arquivo(dados, ArmazenamentoArquivos.tipoSeguro(dados, r.response().contentType())));
            } catch (NoSuchKeyException e) {
                return Optional.empty();
            }
        });
    }

    @Override
    public void apagar(String chave) {
        String k = ArmazenamentoArquivos.exigirChaveValida(chave);
        executar("apagar", () -> s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(k).build()));
    }

    private <T> T executar(String operacao, Supplier<T> chamada) {
        try {
            return chamada.get();
        } catch (SdkException e) {
            String status = e instanceof AwsServiceException s ? " (HTTP " + s.statusCode() + ")" : "";
            log.warn("Armazenamento R2 indisponível ao {}: {}{}", operacao, e.getClass().getSimpleName(), status);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_INDISPONIVEL);
        }
    }
}
