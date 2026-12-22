package br.com.doc.ingest.adapter.nfse.doc;

import br.com.doc.ingest.domain.model.Nsu;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Objects;
import java.util.zip.GZIPInputStream;

/**
 * Decodifica o {@code ArquivoXml} de um item do lote do ADN: base64 (aceita quebras de linha) + gzip.
 * Não faz parse do XML (o extrator é da E6-S03). Corta a leitura no teto, contra gzip bomb.
 */
public final class ArquivoXmlDecoder {

    /** Teto de bytes após descompactar (padrão; configurável no construtor). */
    public static final int TETO_PADRAO_BYTES = 16 * 1024 * 1024;

    private final int tetoBytes;

    public ArquivoXmlDecoder() {
        this(TETO_PADRAO_BYTES);
    }

    public ArquivoXmlDecoder(int tetoBytes) {
        if (tetoBytes <= 0) {
            throw new IllegalArgumentException("tetoBytes deve ser positivo");
        }
        this.tetoBytes = tetoBytes;
    }

    public int tetoBytes() {
        return tetoBytes;
    }

    /** Devolve os bytes descompactados; qualquer falha vira {@link ArquivoXmlInvalidoException}. */
    public byte[] decodificar(Nsu nsu, String arquivoXml) {
        Objects.requireNonNull(nsu, "nsu");
        String prefixo = "ArquivoXml NSU " + nsu.valor();
        if (arquivoXml == null || arquivoXml.isBlank()) {
            throw new ArquivoXmlInvalidoException(prefixo + ": conteúdo vazio");
        }
        byte[] gzip;
        try {
            gzip = Base64.getMimeDecoder().decode(arquivoXml);
        } catch (IllegalArgumentException e) {
            throw new ArquivoXmlInvalidoException(prefixo + ": base64 inválido");
        }
        byte[] bytes;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gzip))) {
            bytes = lerComTeto(in, prefixo);
        } catch (IOException e) {
            throw new ArquivoXmlInvalidoException(prefixo + ": gzip corrompido");
        }
        if (bytes.length == 0) {
            throw new ArquivoXmlInvalidoException(prefixo + ": descompactado vazio");
        }
        return bytes;
    }

    private byte[] lerComTeto(GZIPInputStream in, String prefixo) throws IOException {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        byte[] bloco = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(bloco)) != -1) {
            total += n;
            if (total > tetoBytes) {
                throw new ArquivoXmlInvalidoException(
                        prefixo + ": conteúdo descompactado excede o limite de " + tetoBytes + " bytes");
            }
            saida.write(bloco, 0, n);
        }
        return saida.toByteArray();
    }
}
