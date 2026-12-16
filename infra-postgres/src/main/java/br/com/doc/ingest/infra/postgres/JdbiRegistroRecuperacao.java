package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.RegistroRecuperacao;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import org.jdbi.v3.core.Jdbi;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link RegistroRecuperacao} em Postgres (E3-S11): numa transação, grava a tentativa ({@code returning id}),
 * a entrada do ledger com esse {@code tentativa_id} ({@code on conflict do nothing}) e a mensagem
 * {@code docs.coletados} <b>só se</b> a linha do ledger for nova. Nunca toca no {@code estado_coleta} (inv. 1);
 * qualquer falha desfaz as três gravações (inv. 5).
 */
public final class JdbiRegistroRecuperacao implements RegistroRecuperacao {

    private final Jdbi jdbi;
    private final Clock clock;

    public JdbiRegistroRecuperacao(Jdbi jdbi, Clock clock) {
        this.jdbi = Objects.requireNonNull(jdbi, "jdbi");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void registrar(Tentativa tentativa, Optional<EntradaLedger> entrada, Optional<MensagemOutbox> mensagem) {
        Objects.requireNonNull(tentativa, "tentativa");
        Objects.requireNonNull(entrada, "entrada");
        Objects.requireNonNull(mensagem, "mensagem");
        if (entrada.isEmpty() && mensagem.isPresent()) {
            throw new IllegalArgumentException("mensagem sem entrada no ledger (inv. 5)");
        }
        Instant agora = clock.instant();
        ChaveColeta chave = tentativa.chave();
        jdbi.useTransaction(h -> {
            long tentativaId = TentativaSql.inserir(h, tentativa);
            if (entrada.isEmpty()) {
                return;
            }
            boolean nova = LedgerSql.inserir(h, chave.fonte(), chave.cnpj(), chave.ambiente(),
                    entrada.get(), agora, tentativaId);
            if (nova) {
                mensagem.ifPresent(m -> OutboxSql.inserir(h, m, agora));
            }
        });
    }
}
