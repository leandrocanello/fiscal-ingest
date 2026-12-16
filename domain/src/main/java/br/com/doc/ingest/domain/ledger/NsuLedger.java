package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;

import java.util.List;

/**
 * Porta do NSU Ledger - o core so define a interface; a impl fica na infra.
 */
public interface NsuLedger {

    /**
     * Registra uma entrada no ledger (append-only, idempotente).
     */
    void registrar(FonteId fonte, Cnpj cnpj, EntradaLedger entrada);

    /**
     * Lista todas as entradas do ledger para um (fonte, cnpj).
     * Usado pelo GapCalculator para identificar buracos na sequencia.
     */
    List<EntradaLedger> listarEntradas(FonteId fonte, Cnpj cnpj);

    /**
     * Buracos do ledger de {@code chave}: faixas de NSU ausentes entre o menor e o maior NSU conhecidos
     * (mesma semântica do {@link GapCalculator}), em ordem crescente, cortadas em {@code teto} (inclusive)
     * e limitadas a {@code limite} faixas. Ledger vazio ou sem buracos devolve lista vazia.
     *
     * <p>A implementação deve calcular no armazenamento, sem carregar o ledger inteiro (§1.4, escala).
     * O padrão recusa, para que dublês que não precisam disso não tenham de implementá-lo.
     */
    default List<FaixaNsu> buracos(ChaveColeta chave, Nsu teto, int limite) {
        throw new UnsupportedOperationException("buracos não suportado por " + getClass().getSimpleName());
    }
}
