package br.com.doc.ingest.push;

/**
 * Limites aplicados a todo conteúdo recebido por push (CLAUDE.md §13, inv. 9). Padrões da DA-73,
 * configuráveis pela composição.
 *
 * @param maxBytesCorpo         tamanho máximo do corpo do pedido
 * @param maxBytesXml           tamanho máximo de cada XML
 * @param limiteProfundidade    aninhamento máximo de elementos no XML
 * @param maxEntradas           número máximo de entradas (incluindo diretórios) num ZIP
 * @param maxTotalDescompactado soma máxima dos bytes descompactados de um ZIP, contada durante a leitura
 * @param maxRazao              razão máxima descompactado/compactado de uma entrada...
 * @param limiarRazao           ...aplicada só depois de a entrada passar deste tamanho descompactado
 */
public record LimitesPush(
        long maxBytesCorpo,
        long maxBytesXml,
        int limiteProfundidade,
        int maxEntradas,
        long maxTotalDescompactado,
        int maxRazao,
        long limiarRazao) {

    private static final long MIB = 1024L * 1024L;

    public static final LimitesPush PADRAO =
            new LimitesPush(50 * MIB, 5 * MIB, 64, 10_000, 200 * MIB, 100, MIB);

    public LimitesPush {
        if (maxBytesCorpo <= 0 || maxBytesXml <= 0 || limiteProfundidade <= 0 || maxEntradas <= 0
                || maxTotalDescompactado <= 0 || maxRazao <= 0 || limiarRazao < 0) {
            throw new IllegalArgumentException("limites de push devem ser positivos");
        }
    }
}
