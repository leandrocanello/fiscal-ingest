package br.com.doc.ingest.domain.push;

/**
 * O registro do recebimento não foi concluído; a transação foi desfeita e o reenvio é seguro (o blob já
 * gravado é idempotente). Só um código técnico, <b>sem causa</b>: o texto original pode ter dados (inv. 13).
 */
public class FalhaRecebimentoException extends RuntimeException {

    private final String codigo;

    /** @param codigo código da falha na implementação da porta (no Postgres, o SQLState) */
    public FalhaRecebimentoException(String codigo) {
        super("Falha ao registrar recebimento: codigo=" + codigo);
        this.codigo = codigo;
    }

    public String codigo() {
        return codigo;
    }
}
