package br.com.doc.ingest.push;

/**
 * Tipo de DF-e reconhecido pela raiz do XML recebido por push (CLAUDE.md §10.2 item 3).
 * O {@link #nomeBaseSchema()} é o mesmo nome base do atributo {@code schema} do {@code docZip}
 * da distribuição, para que o {@code ParserDfe} da coleta sirva também ao push (E5-S03).
 */
public enum RaizPush {
    NFE_PROC_55("procNFe"),
    NFE_PROC_65("procNFe"),
    PROC_EVENTO_NFE("procEventoNFe"),
    RES_NFE("resNFe"),
    RES_EVENTO("resEvento"),
    PROC_INUT_NFE("procInutNFe");

    private final String nomeBaseSchema;

    RaizPush(String nomeBaseSchema) {
        this.nomeBaseSchema = nomeBaseSchema;
    }

    /** Nome base do schema equivalente ao do {@code docZip} (sem versão). */
    public String nomeBaseSchema() {
        return nomeBaseSchema;
    }
}
