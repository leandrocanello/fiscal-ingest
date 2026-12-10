package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.blob.BlobIndisponivelException;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.push.CanalRecebimento;
import br.com.doc.ingest.domain.push.NovoRecebimento;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import br.com.doc.ingest.domain.push.PedidoRecebimento;
import br.com.doc.ingest.domain.push.RecebimentoRegistrado;
import br.com.doc.ingest.domain.push.Recebimentos;
import br.com.doc.ingest.domain.push.Sha256DivergenteException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReceberArquivoUseCaseTest {

    // 23:30 em São Paulo do dia 09 = 02:30 UTC do dia 10: a chave usa a data UTC.
    private static final Instant AGORA = Instant.parse("2026-12-10T02:30:00Z");
    private static final byte[] CONTEUDO = "<nfeProc/>".getBytes(StandardCharsets.UTF_8);
    private static final String SHA = Sha256.hex(CONTEUDO);
    private static final OrigemAutenticada ORIGEM = OrigemAutenticada.agente(7L, 42L);

    private final List<String> ordem = new ArrayList<>();
    private final BlobFake blobs = new BlobFake();
    private final RecebimentosFake recebimentos = new RecebimentosFake();
    private final ReceberArquivoUseCase useCase =
            new ReceberArquivoUseCase(blobs, recebimentos, Clock.fixed(AGORA, ZoneOffset.ofHours(-3)));

    @Test
    void blobGravadoAntesDoRegistro() {
        useCase.receber(pedido(null), CONTEUDO);

        assertThat(ordem).containsExactly("blob", "registro");
    }

    @Test
    void chaveDoBlobTemTenantDataESha256() {
        RecebimentoRegistrado r = useCase.receber(pedido(null), CONTEUDO);

        String esperada = "raw/push/7/2026/12/10/" + SHA + ".bin";
        assertThat(blobs.gravados).containsOnlyKeys(esperada);
        assertThat(r.blob()).isEqualTo(new BlobRef(esperada, SHA));
        assertThat(recebimentos.pedidos).singleElement()
                .satisfies(n -> assertThat(n.blob()).isEqualTo(new BlobRef(esperada, SHA)));
    }

    @Test
    void repassaOrigemTamanhoNomeCaminhoEInstante() {
        useCase.receber(new PedidoRecebimento(ORIGEM, "nota 1.xml", "D:\\ERP\\XML\\nota 1.xml", SHA), CONTEUDO);

        NovoRecebimento n = recebimentos.pedidos.get(0);
        assertThat(n.tenantId()).isEqualTo(7L);
        assertThat(n.canal()).isEqualTo(CanalRecebimento.AGENTE);
        assertThat(n.agenteId()).isEqualTo(42L);
        assertThat(n.tamanho()).isEqualTo(CONTEUDO.length);
        assertThat(n.nomeOriginal()).isEqualTo("nota 1.xml");
        assertThat(n.caminhoOrigem()).isEqualTo("D:\\ERP\\XML\\nota 1.xml");
        assertThat(n.recebidoEm()).isEqualTo(AGORA);
    }

    @Test
    void falhaNoBlobNaoRegistraRecebimento() {
        blobs.falhar = true;

        assertThatThrownBy(() -> useCase.receber(pedido(null), CONTEUDO))
                .isInstanceOf(BlobIndisponivelException.class);
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void sha256DeclaradoDivergenteNaoGravaNada() {
        String outro = Sha256.hex("outro".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> useCase.receber(pedido(outro), CONTEUDO))
                .isInstanceOf(Sha256DivergenteException.class)
                .hasMessageNotContaining("nfeProc");
        assertThat(blobs.gravados).isEmpty();
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void sha256DeclaradoAceitaMaiusculas() {
        useCase.receber(pedido(SHA.toUpperCase()), CONTEUDO);

        assertThat(recebimentos.pedidos).hasSize(1);
    }

    @Test
    void corpoVazioERecusado() {
        assertThatThrownBy(() -> useCase.receber(pedido(null), new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(blobs.gravados).isEmpty();
    }

    @Test
    void reenvioDevolveOExistenteSemNovoRegistro() {
        RecebimentoRegistrado primeiro = useCase.receber(pedido(null), CONTEUDO);
        RecebimentoRegistrado segundo = useCase.receber(pedido(null), CONTEUDO);

        assertThat(primeiro.novo()).isTrue();
        assertThat(segundo.novo()).isFalse();
        assertThat(segundo.id()).isEqualTo(primeiro.id());
    }

    @Test
    void pedidoNaoEcoaNomeNemCaminhoNoToString() {
        PedidoRecebimento p = new PedidoRecebimento(ORIGEM, "joao-da-silva.xml", "C:\\Users\\joao", null);

        assertThat(p.toString()).doesNotContain("joao");
    }

    private static PedidoRecebimento pedido(String shaDeclarado) {
        return new PedidoRecebimento(ORIGEM, null, null, shaDeclarado);
    }

    private final class BlobFake implements BlobStore {
        final Map<String, byte[]> gravados = new HashMap<>();
        boolean falhar;

        @Override
        public BlobRef gravar(String chave, byte[] conteudo, String sha256) {
            BlobRef ref = new BlobRef(chave, sha256);
            if (falhar) {
                throw new BlobIndisponivelException(ref);
            }
            ordem.add("blob");
            gravados.put(chave, conteudo.clone());
            return ref;
        }

        @Override
        public Optional<byte[]> ler(BlobRef ref) {
            return Optional.ofNullable(gravados.get(ref.chave())).map(byte[]::clone);
        }
    }

    private final class RecebimentosFake implements Recebimentos {
        final List<NovoRecebimento> pedidos = new ArrayList<>();
        final Map<String, RecebimentoRegistrado> porSha = new HashMap<>();

        @Override
        public RecebimentoRegistrado registrar(NovoRecebimento p) {
            ordem.add("registro");
            pedidos.add(p);
            String k = p.tenantId() + ":" + p.blob().sha256();
            RecebimentoRegistrado existente = porSha.get(k);
            if (existente != null) {
                return new RecebimentoRegistrado(existente.id(), existente.tenantId(), existente.canal(),
                        existente.blob(), existente.tamanho(), existente.recebidoEm(), false);
            }
            RecebimentoRegistrado novo = new RecebimentoRegistrado(porSha.size() + 1L, p.tenantId(), p.canal(),
                    p.blob(), p.tamanho(), p.recebidoEm(), true);
            porSha.put(k, novo);
            return novo;
        }
    }
}
