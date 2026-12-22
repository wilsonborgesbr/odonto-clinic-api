package com.example.demo.armazenamento;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/** Pasta do disco (padrão): desenvolvimento, testes e produção enquanto o R2 não for ativado. O tipo fica em "<chave>.tipo". */
@Component
@ConditionalOnProperty(name = "bokka.arquivos.tipo", havingValue = "local", matchIfMissing = true)
public class ArmazenamentoLocal implements ArmazenamentoArquivos {

    private final Path raiz;

    public ArmazenamentoLocal(@Value("${bokka.arquivos.pasta:./dados/arquivos}") String pasta) {
        this.raiz = Path.of(pasta).toAbsolutePath().normalize();
    }

    private Path caminho(String chave) {
        Path p = raiz.resolve(ArmazenamentoArquivos.exigirChaveValida(chave)).normalize();
        if (!p.startsWith(raiz)) {
            throw new IllegalArgumentException("Chave de arquivo inválida.");
        }
        return p;
    }

    private static Path tipoDe(Path arquivo) {
        return arquivo.resolveSibling(arquivo.getFileName() + ".tipo");
    }

    @Override
    public void gravar(String chave, byte[] dados, String tipo) {
        Path destino = caminho(chave);
        Path temp = null;
        try {
            Files.createDirectories(destino.getParent());
            temp = Files.createTempFile(destino.getParent(), ".envio", ".tmp");
            Files.write(temp, dados);
            try {
                Files.move(temp, destino, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, destino, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(tipoDe(destino), tipo, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Falha ao gravar arquivo local.", e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignorada) {
                    // o temporário fica para trás, sem afetar a foto gravada
                }
            }
        }
    }

    @Override
    public Optional<Arquivo> ler(String chave) {
        Path origem = caminho(chave);
        try {
            byte[] dados = Files.readAllBytes(origem);
            String informado = Files.exists(tipoDe(origem)) ? Files.readString(tipoDe(origem), StandardCharsets.UTF_8) : null;
            return Optional.of(new Arquivo(dados, ArmazenamentoArquivos.tipoSeguro(dados, informado)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException("Falha ao ler arquivo local.", e);
        }
    }

    @Override
    public void apagar(String chave) {
        Path alvo = caminho(chave);
        try {
            Files.deleteIfExists(alvo);
            Files.deleteIfExists(tipoDe(alvo));
        } catch (IOException e) {
            throw new UncheckedIOException("Falha ao apagar arquivo local.", e);
        }
    }
}
