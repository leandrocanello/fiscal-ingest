package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.push.NovoRecebimento;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import br.com.doc.ingest.domain.push.PedidoRecebimento;
import br.com.doc.ingest.domain.push.RecebimentoRegistrado;
import br.com.doc.ingest.domain.push.Recebimentos;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Inv. 5 e 8 na porta push: recebimentos = sha256 distintos; o blob sempre precede o registro. */
class ReceberArquivoPropriedadesTest {

    private static final OrigemAutenticada ORIGEM = OrigemAutenticada.agente(7L, 42L);

    @Provide
    Arbitrary<List<Integer>> sequencias() {
        // índices em 0..4 = 5 conteúdos possíveis, com repetição e ordem livre
        return Arbitraries.integers().between(0, 4).list().ofMinSize(1).ofMaxSize(40);
    }

    @Property
    void recebimentosIgualShasDistintosEBlobSempreAntes(@ForAll("sequencias") List<Integer> envios) {
        List<String> ordem = new ArrayList<>();
        Set<String> blobsGravados = new HashSet<>();
        Map<String, RecebimentoRegistrado> porSha = new HashMap<>();
        boolean[] registroSemBlob = {false};

        BlobStore blobs = new BlobStore() {
            @Override
            public BlobRef gravar(String chave, byte[] conteudo, String sha256) {
                ordem.add("blob");
                blobsGravados.add(chave);
                return new BlobRef(chave, sha256);
            }

            @Override
            public Optional<byte[]> ler(BlobRef ref) {
                return Optional.empty();
            }
        };
        Recebimentos recebimentos = (NovoRecebimento p) -> {
            ordem.add("registro");
            if (!blobsGravados.contains(p.blob().chave())) {
                registroSemBlob[0] = true;
            }
            RecebimentoRegistrado ex = porSha.get(p.blob().sha256());
            if (ex != null) {
                return new RecebimentoRegistrado(ex.id(), ex.tenantId(), ex.canal(), ex.blob(), ex.tamanho(),
                        ex.recebidoEm(), false);
            }
            RecebimentoRegistrado novo = new RecebimentoRegistrado(porSha.size() + 1L, p.tenantId(), p.canal(),
                    p.blob(), p.tamanho(), p.recebidoEm(), true);
            porSha.put(p.blob().sha256(), novo);
            return novo;
        };
        var useCase = new ReceberArquivoUseCase(blobs, recebimentos,
                Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), ZoneOffset.UTC));

        Set<String> distintos = new HashSet<>();
        for (int i : envios) {
            byte[] conteudo = ("<nfeProc n=\"" + i + "\"/>").getBytes(StandardCharsets.UTF_8);
            distintos.add(Sha256.hex(conteudo));
            useCase.receber(new PedidoRecebimento(ORIGEM, null, null, null), conteudo);
        }

        assertThat(porSha).hasSize(distintos.size());
        assertThat(registroSemBlob[0]).isFalse();
        // em toda chamada, o blob vem imediatamente antes do registro
        for (int i = 0; i < ordem.size(); i += 2) {
            assertThat(ordem.get(i)).isEqualTo("blob");
            assertThat(ordem.get(i + 1)).isEqualTo("registro");
        }
    }
}
