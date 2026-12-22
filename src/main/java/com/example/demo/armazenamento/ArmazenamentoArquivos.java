package com.example.demo.armazenamento;

import java.util.Optional;

/** Arquivos fora do MongoDB (fotos de pacientes): pasta local ou R2, conforme bokka.arquivos.tipo (docs/contrato-fotos-cadastros.md). */
public interface ArmazenamentoArquivos {

    record Arquivo(byte[] dados, String tipo) {}

    void gravar(String chave, byte[] dados, String tipo);

    Optional<Arquivo> ler(String chave);

    /** Sem erro quando a chave não existe. */
    void apagar(String chave);

    /** Tipo servido: o da assinatura do arquivo; se não reconhecida, o informado só quando é PNG, JPEG ou WebP. */
    static String tipoSeguro(byte[] dados, String informado) {
        String detectado = com.example.demo.util.TipoImagem.detectar(dados, true);
        if (detectado != null) {
            return detectado;
        }
        return informado != null && java.util.Set.of("image/png", "image/jpeg", "image/webp").contains(informado.trim().toLowerCase())
                ? informado.trim().toLowerCase() : "application/octet-stream";
    }

    /** Chave só com letras, números, '-', '_' e '/' entre segmentos: evita sair da pasta ou do prefixo da clínica. */
    static String exigirChaveValida(String chave) {
        if (chave == null || !chave.matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")) {
            throw new IllegalArgumentException("Chave de arquivo inválida.");
        }
        return chave;
    }
}
