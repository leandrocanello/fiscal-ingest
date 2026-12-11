package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.outbox.Publicador;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;

import java.util.List;
import java.util.Map;

/**
 * Sequenciador único do feed (§11.3, ADR-020, DA-77): consome {@code catalogo.mudancas} do relay e grava em
 * {@code feed} com {@code seq = último + 1}. O lock da linha de {@code feed_sequencia} serializa os escritores até
 * o commit, então nenhum leitor de {@code desde=N} vê um {@code seq} maior antes de um menor estar confirmado
 * (invariante 11). Idempotente pela chave da mensagem: o relay entrega pelo menos uma vez, o feed grava uma só,
 * e a checagem vem depois do lock para duas entregas simultâneas não gastarem dois números.
 */
public final class SequenciadorFeed implements Publicador {

    private static final List<String> CAMPOS = List.of("tenant_id", "empresa_id", "documento_id", "tipo", "ocorrido_em");

    private final Jdbi jdbi;

    public SequenciadorFeed(Jdbi jdbi) {
        this.jdbi = jdbi;
    }

    @Override
    public void publicar(MensagemOutbox mensagem) {
        if (!CodecMudancaCatalogo.TOPICO.equals(mensagem.topico())) {
            throw new IllegalArgumentException("tópico não suportado pelo sequenciador: " + mensagem.topico());
        }
        jdbi.useTransaction(h -> {
            long tenantId = lerTenant(h, mensagem.payloadJson());
            h.createQuery("select set_config(:variavel, :tenant, true)")
                    .bind("variavel", TransacaoPorTenant.VARIAVEL_TENANT)
                    .bind("tenant", Long.toString(tenantId))
                    .mapTo(String.class).one();
            h.createQuery("select ultimo from feed_sequencia where id = 1 for update")
                    .mapTo(Long.class).one();
            boolean jaGravado = h.createQuery("select exists (select 1 from feed where origem_idempotencia = :o)")
                    .bind("o", mensagem.chaveIdempotencia())
                    .mapTo(Boolean.class).one();
            if (jaGravado) {
                return;
            }
            long seq = h.createQuery("update feed_sequencia set ultimo = ultimo + 1 where id = 1 returning ultimo")
                    .mapTo(Long.class).one();
            h.createUpdate("""
                            insert into feed (seq, tenant_id, empresa_id, documento_id, tipo_mudanca, ocorrido_em,
                                              origem_idempotencia)
                            select :seq, cast(p ->> 'tenant_id' as bigint), cast(p ->> 'empresa_id' as bigint),
                                   cast(p ->> 'documento_id' as bigint), p ->> 'tipo',
                                   cast(p ->> 'ocorrido_em' as timestamptz), :origem
                            from (select cast(:payload as jsonb) as p) x
                            """)
                    .bind("seq", seq)
                    .bind("origem", mensagem.chaveIdempotencia())
                    .bind("payload", mensagem.payloadJson())
                    .execute();
        });
    }

    /** Confere os campos obrigatórios do payload e devolve o tenant. Mensagem sem algum campo é recusada inteira. */
    private static long lerTenant(Handle h, String payload) {
        Map<String, Boolean> presentes = h.createQuery("""
                        select k, (cast(:payload as jsonb) ->> k) is not null as presente
                        from unnest(cast(:campos as text[])) as k
                        """)
                .bind("payload", payload)
                .bindArray("campos", String.class, CAMPOS)
                .reduceRows(new java.util.HashMap<String, Boolean>(), (m, rv) -> {
                    m.put(rv.getColumn("k", String.class), rv.getColumn("presente", Boolean.class));
                    return m;
                });
        for (String campo : CAMPOS) {
            if (!Boolean.TRUE.equals(presentes.get(campo))) {
                throw new IllegalArgumentException("payload de catalogo.mudancas sem o campo " + campo);
            }
        }
        return h.createQuery("select cast(cast(:payload as jsonb) ->> 'tenant_id' as bigint)")
                .bind("payload", payload)
                .mapTo(Long.class).one();
    }
}
