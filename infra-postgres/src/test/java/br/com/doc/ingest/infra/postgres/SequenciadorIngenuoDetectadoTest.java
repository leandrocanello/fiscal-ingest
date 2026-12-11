package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.outbox.Publicador;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prova de que a corrida de {@link FeedSemBuracosPropriedadesTest} pega o defeito da §11.3: um sequenciador que
 * tira o {@code seq} de uma sequence ({@code nextval}, atribuído antes do commit, sem lock) deixa um leitor de
 * {@code desde=N} ver o 11 antes de o 10 confirmar, e o 10 se perde para ele. Em até 20 rodadas, algum leitor
 * tem de pular item.
 */
class SequenciadorIngenuoDetectadoTest {

    /** Só em teste: o jeito errado (§11.3), {@code seq = nextval(...)}. */
    static final class SequenciadorIngenuo implements Publicador {

        private final Jdbi jdbi;

        SequenciadorIngenuo(Jdbi jdbi) {
            this.jdbi = jdbi;
        }

        @Override
        public void publicar(MensagemOutbox mensagem) {
            jdbi.useTransaction(h -> {
                h.createQuery("select set_config(:v, cast(cast(:p as jsonb) ->> 'tenant_id' as text), true)")
                        .bind("v", TransacaoPorTenant.VARIAVEL_TENANT)
                        .bind("p", mensagem.payloadJson())
                        .mapTo(String.class).one();
                h.createUpdate("""
                                insert into feed (seq, tenant_id, empresa_id, documento_id, tipo_mudanca, ocorrido_em,
                                                  origem_idempotencia)
                                select nextval('feed_ingenuo_seq'), cast(p ->> 'tenant_id' as bigint),
                                       cast(p ->> 'empresa_id' as bigint), cast(p ->> 'documento_id' as bigint),
                                       p ->> 'tipo', cast(p ->> 'ocorrido_em' as timestamptz), :o
                                from (select cast(:p as jsonb) as p) x
                                on conflict (origem_idempotencia) do nothing
                                """)
                        .bind("o", mensagem.chaveIdempotencia())
                        .bind("p", mensagem.payloadJson())
                        .execute();
            });
        }
    }

    @Test
    void sequenciadorComNextvalDeixaLeitorPularItem() throws InterruptedException {
        var corrida = new CorridaFeed("feed_ingenuo");
        var ingenuo = new SequenciadorIngenuo(corrida.app);

        boolean pulou = false;
        for (int rodada = 0; rodada < 20 && !pulou; rodada++) {
            corrida.limpar();
            pulou = !corrida.rodar(ingenuo, 8, 30, 2, rodada).leiturasErradas().isEmpty();
        }

        assertThat(pulou).as("algum leitor pulou item com o sequenciador ingênuo").isTrue();
    }
}
