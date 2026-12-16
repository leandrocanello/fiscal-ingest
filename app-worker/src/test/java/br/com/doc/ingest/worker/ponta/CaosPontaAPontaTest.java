package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.worker.coleta.ResultadoColeta;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import static br.com.doc.ingest.worker.ponta.MontagemPontaAPonta.AMBIENTE;
import static br.com.doc.ingest.worker.ponta.MontagemPontaAPonta.FONTE;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.chave;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.procNFe;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.resNFe;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Caos do ponta a ponta (E3-S08, §15 item 7): queda no meio, dois workers, consumidor que falha, relay duplicado. */
class CaosPontaAPontaTest {

    private static final Cnpj EMPRESA = new Cnpj("55555555000191");
    private static final Cnpj FORNECEDOR = new Cnpj("66666666000191");

    private static void carregar(MontagemPontaAPonta m) {
        String chaveN1 = chave(FORNECEDOR, 1);
        m.fake.preCarregarXml(EMPRESA, new Nsu(1), "resNFe_v1.01.xsd", resNFe(chaveN1, FORNECEDOR));
        m.fake.preCarregarXml(EMPRESA, new Nsu(2), "procNFe_v4.00.xsd",
                procNFe(chaveN1, FORNECEDOR, EMPRESA, List.of()));
    }

    private static MontagemPontaAPonta preparar(MontagemPontaAPonta m) {
        long tenant = m.tenant();
        m.empresa(tenant, EMPRESA, "EMPRESA");
        m.cadastrarColeta(EMPRESA);
        carregar(m);
        return m;
    }

    private static long[] contagens(MontagemPontaAPonta m) {
        return new long[] {m.contar("ledger_nsu"), m.contar("documento"), m.contar("arquivo"),
                m.contar("proveniencia"), m.contar("documento_empresa")};
    }

    @Test
    void quedaDepoisDeBuscarAntesDeConfirmarRelêSemPerda() {
        BlobStoreEmMemoria blobs = new BlobStoreEmMemoria();
        // referência: execução sem falha
        MontagemPontaAPonta limpo = preparar(new MontagemPontaAPonta(blobs));
        limpo.ciclo();
        limpo.relay.publicarPendentes();
        long[] esperado = contagens(limpo);

        AtomicBoolean falhou = new AtomicBoolean();
        UnaryOperator<EstadoColetaRepositorio> queda = real -> (EstadoColetaRepositorio) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {EstadoColetaRepositorio.class}, (p, metodo, args) -> {
                    if (metodo.getName().equals("confirmarLote") && falhou.compareAndSet(false, true)) {
                        throw new IllegalStateException("queda simulada");
                    }
                    try {
                        return metodo.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        MontagemPontaAPonta m = preparar(new MontagemPontaAPonta(new BlobStoreEmMemoria(), queda));
        // o modo estrito (656 ao recuar abaixo do maior NSU servido) não vale aqui: reler o MESMO cursor depois da
        // queda é o cenário; se a SEFAZ real tolera isso é [VALIDAR] (PARA-VOCE)
        m.fake.modoEstrito(false);

        assertThatThrownBy(m::ciclo).hasMessageContaining("queda simulada");
        assertThat(m.contar("ledger_nsu")).isZero();
        assertThat(m.fake.cursoresRecebidos(EMPRESA)).hasSize(1);

        m.clock.avancar(MontagemPontaAPonta.POLITICA.lease().plusSeconds(1));
        assertThat(m.ciclo()).singleElement().isInstanceOf(ResultadoColeta.Concluida.class);
        m.relay.publicarPendentes();

        // o mesmo cursor foi relido, nunca um anterior ao consumido
        assertThat(m.fake.cursoresRecebidos(EMPRESA)).hasSize(2);
        assertThat(m.fake.cursoresRecebidos(EMPRESA).get(1)).isEqualTo(m.fake.cursoresRecebidos(EMPRESA).get(0));
        assertThat(contagens(m)).containsExactly(esperado);
    }

    @RepeatedTest(5)
    void doisWorkersNoMesmoCnpjSoUmColeta() throws Exception {
        MontagemPontaAPonta m = preparar(new MontagemPontaAPonta(new BlobStoreEmMemoria()));
        long versaoAntes = m.estado.carregar(new ChaveColeta(FONTE, EMPRESA, AMBIENTE)).orElseThrow().versao();
        CyclicBarrier barreira = new CyclicBarrier(2);
        List<ResultadoColeta> resultados = java.util.Collections.synchronizedList(new ArrayList<>());
        List<Throwable> erros = java.util.Collections.synchronizedList(new ArrayList<>());

        List<Thread> threads = new ArrayList<>();
        for (int i = 1; i <= 2; i++) {
            String dono = "worker-" + i;
            threads.add(Thread.ofVirtual().start(() -> {
                try {
                    barreira.await();
                    List<ColetaReivindicada> rs = m.fila.reivindicar(
                            new PedidoReivindicacao(dono, MontagemPontaAPonta.POLITICA.lease(), 10));
                    rs.forEach(r -> resultados.add(m.coletor.coletar(r)));
                } catch (Throwable t) {
                    erros.add(t);
                }
            }));
        }
        for (Thread t : threads) {
            t.join();
        }

        assertThat(erros).isEmpty();
        assertThat(resultados).hasSize(1);
        assertThat(m.estado.carregar(new ChaveColeta(FONTE, EMPRESA, AMBIENTE)).orElseThrow().versao())
                .isEqualTo(versaoAntes + 1);
        assertThat(m.fake.cursoresRecebidos(EMPRESA)).hasSize(1);
        assertThat(m.contar("ledger_nsu")).isEqualTo(2);
    }

    /** Blob que some na primeira leitura (indisponibilidade passageira do object store). */
    private static final class BlobInstavel implements BlobStore {
        private final BlobStore real = new BlobStoreEmMemoria();
        private final AtomicBoolean falhaPendente = new AtomicBoolean(true);

        @Override
        public BlobRef gravar(String chave, byte[] conteudo, String sha256) {
            return real.gravar(chave, conteudo, sha256);
        }

        @Override
        public Optional<byte[]> ler(BlobRef ref) {
            if (falhaPendente.compareAndSet(true, false)) {
                return Optional.empty();
            }
            return real.ler(ref);
        }
    }

    @Test
    void consumidorFalhaUmaVezEReprocessa() {
        MontagemPontaAPonta m = preparar(new MontagemPontaAPonta(new BlobInstavel()));
        m.ciclo();

        assertThatThrownBy(m.relay::publicarPendentes).isInstanceOf(RuntimeException.class);
        assertThat(m.escalar("select count(*) from outbox where publicado_em is null")).isPositive();

        m.relay.publicarPendentes();

        assertThat(m.escalar("select count(*) from outbox where publicado_em is null")).isZero();
        assertThat(m.contar("documento")).isEqualTo(1);
        assertThat(m.contar("arquivo")).isEqualTo(2);
        assertThat(m.contar("proveniencia")).isEqualTo(2);
    }

    @Test
    void relayRepublicaSemDuplicar() {
        MontagemPontaAPonta m = preparar(new MontagemPontaAPonta(new BlobStoreEmMemoria()));
        m.ciclo();
        m.relay.publicarPendentes();
        long[] antes = contagens(m);

        // simula a queda entre publicar e marcar (o trigger não deixa desmarcar): a mesma mensagem é entregue de novo
        List<MensagemOutbox> mensagens = m.admin.withHandle(h -> h.createQuery("""
                select topico, chave, versao_schema, chave_idempotencia, cast(payload as text) as payload
                from outbox where topico = 'docs.coletados' order by id""") // catalogo.mudancas fica de fora (DA-87)
                .map((rs, ctx) -> new MensagemOutbox(rs.getString("topico"), rs.getString("chave"),
                        rs.getInt("versao_schema"), rs.getString("chave_idempotencia"), rs.getString("payload")))
                .list());
        assertThat(mensagens).hasSize(2);
        mensagens.forEach(m.consumidor::publicar);
        mensagens.forEach(m.consumidor::publicar);

        assertThat(contagens(m)).containsExactly(antes);
        assertThat(m.contar("documento")).isEqualTo(1);
        assertThat(m.contar("proveniencia")).isEqualTo(2);
    }
}
