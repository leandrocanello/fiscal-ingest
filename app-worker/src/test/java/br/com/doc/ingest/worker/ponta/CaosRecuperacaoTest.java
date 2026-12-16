package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;
import br.com.doc.ingest.domain.ledger.RegistroRecuperacao;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.worker.coleta.ResultadoColeta;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import static br.com.doc.ingest.worker.ponta.MontagemPontaAPonta.AMBIENTE;
import static br.com.doc.ingest.worker.ponta.MontagemPontaAPonta.FONTE;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.chave;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.procNFe;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.resNFe;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Caos da recuperação de buracos (E3-S11, §15 item 7): o lote "pula" o NSU 2, que só é servido por consNSU.
 * Queda entre a consulta pontual e o registro → o próximo ciclo recupera sem perda nem duplicata (inv. 5);
 * o relay que republica a mensagem do recuperado não duplica o catálogo. A recuperação nunca mexe no cursor (inv. 1).
 */
class CaosRecuperacaoTest {

    private static final Cnpj EMPRESA = new Cnpj("55555555000191");
    private static final Cnpj FORNECEDOR = new Cnpj("66666666000191");
    private static final Nsu BURACO = new Nsu(2);
    private static final PoliticaRecuperacao LIGADA = PoliticaRecuperacao.PADRAO.comLigada(true);
    /** Passa do due_at da pausa padrão e do bloqueio do Vazio (1h). */
    private static final Duration ENTRE_CICLOS = Duration.ofHours(2);

    private static MontagemPontaAPonta preparar(MontagemPontaAPonta m, boolean ocultar) {
        long tenant = m.tenant();
        m.empresa(tenant, EMPRESA, "EMPRESA");
        m.cadastrarColeta(EMPRESA);
        String n1 = chave(FORNECEDOR, 1);
        String n2 = chave(FORNECEDOR, 2);
        m.fake.preCarregarXml(EMPRESA, new Nsu(1), "resNFe_v1.01.xsd", resNFe(n1, FORNECEDOR));
        m.fake.preCarregarXml(EMPRESA, BURACO, "procNFe_v4.00.xsd", procNFe(n1, FORNECEDOR, EMPRESA, List.of()));
        m.fake.preCarregarXml(EMPRESA, new Nsu(3), "procNFe_v4.00.xsd", procNFe(n2, FORNECEDOR, EMPRESA, List.of()));
        if (ocultar) {
            m.fake.ocultarNoLote(EMPRESA, BURACO);
        }
        return m;
    }

    private static long[] contagens(MontagemPontaAPonta m) {
        return new long[] {m.contar("ledger_nsu"), m.escalar("select count(*) from outbox where topico = 'docs.coletados'"),
                m.contar("documento"), m.contar("arquivo"), m.contar("proveniencia"), m.contar("documento_empresa")};
    }

    /** Referência: o lote serve os três NSUs, sem buraco e sem recuperação. */
    private static long[] esperado() {
        MontagemPontaAPonta limpo = preparar(new MontagemPontaAPonta(new BlobStoreEmMemoria()), false);
        limpo.ciclo();
        limpo.relay.publicarPendentes();
        return contagens(limpo);
    }

    private static PosicaoColeta posicao(MontagemPontaAPonta m) {
        return m.estado.carregar(new ChaveColeta(FONTE, EMPRESA, AMBIENTE)).orElseThrow();
    }

    private static long tentativasConsNsu(MontagemPontaAPonta m) {
        return m.escalar("select count(*) from ledger_tentativa where tipo = 'CONS_NSU'");
    }

    @Test
    void quedaAntesDeRegistrarRecuperaNoProximoCiclo() {
        long[] esperado = esperado();

        AtomicBoolean caiu = new AtomicBoolean();
        UnaryOperator<RegistroRecuperacao> queda = real -> (tentativa, entrada, mensagem) -> {
            if (entrada.isPresent() && caiu.compareAndSet(false, true)) {
                throw new IllegalStateException("queda simulada");
            }
            real.registrar(tentativa, entrada, mensagem);
        };
        MontagemPontaAPonta m = preparar(new MontagemPontaAPonta(new BlobStoreEmMemoria(), null, LIGADA, queda), true);

        // ciclo 1: ledger vazio, nada a recuperar; o lote serve 1 e 3 e o 2 vira buraco
        assertThat(m.ciclo()).singleElement().isInstanceOf(ResultadoColeta.Concluida.class);
        assertThat(m.escalar("select count(*) from ledger_nsu where nsu = 2")).isZero();
        PosicaoColeta depoisDoLote = posicao(m);
        assertThat(depoisDoLote.ultNsu()).isEqualTo(new Nsu(3));

        // ciclo 2: consNSU serve o 2, mas o processo cai antes de registrar
        m.clock.avancar(ENTRE_CICLOS);
        assertThatThrownBy(m::ciclo).hasMessageContaining("queda simulada");
        assertThat(m.fake.nsusPontuaisPedidos(EMPRESA)).containsExactly(BURACO);
        assertThat(m.escalar("select count(*) from ledger_nsu where nsu = 2")).isZero();
        assertThat(tentativasConsNsu(m)).isZero();
        assertThat(posicao(m)).isEqualTo(depoisDoLote);

        // ciclo 3: depois do lease, o buraco continua aberto e é recuperado
        m.clock.avancar(MontagemPontaAPonta.POLITICA.lease().plusSeconds(1));
        assertThat(m.ciclo()).singleElement().isInstanceOf(ResultadoColeta.Vazia.class);
        m.relay.publicarPendentes();

        assertThat(m.fake.nsusPontuaisPedidos(EMPRESA)).containsExactly(BURACO, BURACO);
        assertThat(tentativasConsNsu(m)).isEqualTo(1);
        assertThat(m.escalar("""
                select count(*) from ledger_nsu l join ledger_tentativa t on t.id = l.tentativa_id
                where l.nsu = 2 and t.tipo = 'CONS_NSU' and t.nsu_pedido = 2""")).isEqualTo(1);
        assertThat(m.escalar("select count(*) from outbox where publicado_em is null")).isZero();
        assertThat(contagens(m)).containsExactly(esperado);
        // inv. 1: a recuperação não mexeu no cursor; só o Vazio do lote pode ter tocado o estado (sem avançar)
        assertThat(posicao(m).ultNsu()).isEqualTo(new Nsu(3));
        assertThat(m.fake.cursoresRecebidos(EMPRESA)).extracting(c -> c.token().isEmpty() ? 0L : Long.parseLong(c.token()))
                .isSorted();
    }

    @Test
    void relayRepublicaRecuperadoSemDuplicar() {
        long[] esperado = esperado();
        MontagemPontaAPonta m = preparar(new MontagemPontaAPonta(new BlobStoreEmMemoria(), null, LIGADA, null), true);
        m.ciclo();
        m.clock.avancar(ENTRE_CICLOS);
        m.ciclo();
        m.relay.publicarPendentes();
        assertThat(contagens(m)).containsExactly(esperado);

        // queda entre publicar e marcar: a mensagem do recuperado é entregue de novo, duas vezes
        List<MensagemOutbox> recuperado = m.admin.withHandle(h -> h.createQuery("""
                select topico, chave, versao_schema, chave_idempotencia, cast(payload as text) as payload
                from outbox where topico = 'docs.coletados' and chave_idempotencia like :sufixo""")
                .bind("sufixo", "%:" + EMPRESA.valor() + ":2")
                .map((rs, ctx) -> new MensagemOutbox(rs.getString("topico"), rs.getString("chave"),
                        rs.getInt("versao_schema"), rs.getString("chave_idempotencia"), rs.getString("payload")))
                .list());
        assertThat(recuperado).hasSize(1);
        m.consumidor.publicar(recuperado.get(0));
        m.consumidor.publicar(recuperado.get(0));

        assertThat(contagens(m)).containsExactly(esperado);
        assertThat(m.escalar("select count(*) from ledger_nsu where nsu = 2")).isEqualTo(1);
    }
}
