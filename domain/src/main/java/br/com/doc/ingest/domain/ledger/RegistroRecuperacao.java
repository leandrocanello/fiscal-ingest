package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.outbox.MensagemOutbox;

import java.util.Optional;

/**
 * Porta de gravação da recuperação de buraco (E3-S11): tentativa + entrada do ledger + mensagem
 * {@code docs.coletados}, numa transação só (inv. 5, ADR-015). Nunca toca no cursor (inv. 1).
 *
 * <p>A entrada é gravada com o id da tentativa e de forma idempotente; a mensagem só é publicada se a
 * entrada for nova. Sem entrada, grava só a tentativa (ex.: {@code Vazio}, falha, Ok sem bruto).
 */
public interface RegistroRecuperacao {

    void registrar(Tentativa tentativa, Optional<EntradaLedger> entrada, Optional<MensagemOutbox> mensagem);
}
