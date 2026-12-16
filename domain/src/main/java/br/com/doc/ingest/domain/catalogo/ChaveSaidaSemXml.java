package br.com.doc.ingest.domain.catalogo;

import br.com.doc.ingest.domain.model.ChaveAcesso;
import java.time.Instant;
import java.util.Objects;

/**
 * Nota de SAÍDA que o catálogo conhece pela chave, mas sem XML completo confiável (ADR-032, DA-104).
 * Só metadado: sem bytes, sem {@code BlobRef} e sem destinatário (inv. 3 e 13). O {@code toString}
 * herda a máscara da {@link ChaveAcesso}.
 *
 * @param documentoId    documento do catálogo (também é o cursor da paginação)
 * @param chave          chave de acesso
 * @param serie          série, lida da chave (DA-103)
 * @param numero         número, lido da chave
 * @param modelo         modelo, lido da chave
 * @param situacao       situação atual do documento
 * @param conhecidaDesde quando chegou o primeiro arquivo do documento
 * @param xmlSoDeclarado existe {@code COMPLETO}, mas só com confiança {@code DECLARADO} (§4)
 */
public record ChaveSaidaSemXml(
        long documentoId,
        ChaveAcesso chave,
        int serie,
        long numero,
        String modelo,
        SituacaoDocumento situacao,
        Instant conhecidaDesde,
        boolean xmlSoDeclarado) {

    public ChaveSaidaSemXml {
        if (documentoId <= 0) {
            throw new IllegalArgumentException("documentoId deve ser positivo");
        }
        Objects.requireNonNull(chave, "chave");
        Objects.requireNonNull(modelo, "modelo");
        Objects.requireNonNull(situacao, "situacao");
        Objects.requireNonNull(conhecidaDesde, "conhecidaDesde");
        if (serie != chave.serie() || numero != chave.numero() || !modelo.equals(chave.modelo())) {
            throw new IllegalArgumentException("série, número e modelo devem ser os da chave");
        }
    }

    /** Monta o item derivando série, número e modelo da chave. */
    public static ChaveSaidaSemXml daChave(
            long documentoId, ChaveAcesso chave, SituacaoDocumento situacao, Instant conhecidaDesde, boolean xmlSoDeclarado) {
        Objects.requireNonNull(chave, "chave");
        return new ChaveSaidaSemXml(
                documentoId, chave, chave.serie(), chave.numero(), chave.modelo(), situacao, conhecidaDesde, xmlSoDeclarado);
    }
}
