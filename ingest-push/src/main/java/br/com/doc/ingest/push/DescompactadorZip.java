package br.com.doc.ingest.push;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Abre o corpo recebido por push (CLAUDE.md §13, inv. 9). Sem o magic {@code PK\3\4}, o corpo é um
 * item único. Com ele, lê as entradas em blocos, só em memória (nada vai para disco), e recusa:
 * mais entradas que o limite, soma descompactada acima do teto (contada enquanto lê, sem confiar no
 * tamanho declarado no cabeçalho), razão de compressão suspeita, ZIP aninhado e ZIP corrompido.
 * Nunca lança por conteúdo hostil.
 */
public final class DescompactadorZip {

    private static final int BLOCO = 8 * 1024;

    private final LimitesPush limites;

    public DescompactadorZip(LimitesPush limites) {
        this.limites = Objects.requireNonNull(limites, "limites");
    }

    public ConteudoPush descompactar(String nomeOriginal, byte[] corpo) {
        Objects.requireNonNull(nomeOriginal, "nomeOriginal");
        Objects.requireNonNull(corpo, "corpo");
        if (!ehZip(corpo)) {
            return new ConteudoPush.Itens(List.of(new ItemPush(nomeOriginal, corpo)));
        }
        try {
            return lerZip(corpo);
        } catch (IOException | RuntimeException e) {
            // ZipException, EOF, IllegalArgumentException de nome mal codificado etc.
            return new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_INVALIDO);
        }
    }

    private ConteudoPush lerZip(byte[] corpo) throws IOException {
        var contador = new ContadorDeLeitura(new ByteArrayInputStream(corpo));
        List<ItemPush> itens = new ArrayList<>();
        int entradas = 0;
        long total = 0;
        byte[] bloco = new byte[BLOCO];
        try (var zip = new ZipInputStream(contador)) {
            ZipEntry entrada;
            while ((entrada = zip.getNextEntry()) != null) {
                if (++entradas > limites.maxEntradas()) {
                    return new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_ENTRADAS);
                }
                if (entrada.isDirectory()) {
                    continue;
                }
                long inicioComprimido = contador.lidos;
                long lidosEntrada = 0;
                var saida = new ByteArrayOutputStream();
                int n;
                while ((n = zip.read(bloco)) > 0) {
                    lidosEntrada += n;
                    total += n;
                    if (total > limites.maxTotalDescompactado()) {
                        return new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_BOMBA);
                    }
                    // O contador corre à frente (buffer do inflater), o que só subestima a razão.
                    long comprimido = Math.max(1, contador.lidos - inicioComprimido);
                    if (lidosEntrada > limites.limiarRazao() && lidosEntrada / comprimido > limites.maxRazao()) {
                        return new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_BOMBA);
                    }
                    saida.write(bloco, 0, n);
                }
                byte[] conteudo = saida.toByteArray();
                if (ehZip(conteudo)) {
                    return new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_ANINHADO);
                }
                itens.add(new ItemPush(entrada.getName(), conteudo));
            }
        }
        if (entradas == 0) {
            return new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_INVALIDO);
        }
        return new ConteudoPush.Itens(itens);
    }

    static boolean ehZip(byte[] b) {
        return b.length >= 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4;
    }

    /** Conta os bytes compactados consumidos pelo {@link ZipInputStream}. */
    private static final class ContadorDeLeitura extends FilterInputStream {
        long lidos;

        ContadorDeLeitura(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                lidos++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                lidos += n;
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long s = super.skip(n);
            lidos += s;
            return s;
        }
    }
}
