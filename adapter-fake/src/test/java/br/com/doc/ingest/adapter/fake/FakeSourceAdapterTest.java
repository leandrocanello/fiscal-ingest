package br.com.doc.ingest.adapter.fake;

import br.com.doc.ingest.domain.adapter.*;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Testes do FakeSourceAdapter - adapter em memoria para testar o core sem SEFAZ.
 *
 * Cenarios testados:
 * - descritor retorna fonte + capacidades corretas
 * - buscarLote retorna documentos pre-configurados com Ok
 * - buscarLote retorna Vazio quando nao ha documentos
 * - buscarUm retorna documento especifico por NSU
 * - buscarUm retorna Vazio quando NSU nao existe
 */
@DisplayName("FakeSourceAdapter (adapter em memoria)")
class FakeSourceAdapterTest {

    private final FonteId fonte = new FonteId("NFE_AN");
    private final Cnpj cnpj = new Cnpj("12345678000195");

    @Nested
    @DisplayName("Descritor")
    class Descritor {

        @Test
        @DisplayName("deve retornar descritor com fonte e capacidades corretas")
        void deveRetornarDescritor() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);

            AdapterDescriptor descritor = adapter.descritor();

            assertThat(descritor.fonteId()).isEqualTo(fonte);
            assertThat(descritor.capacidades().fazLote()).isTrue();
            assertThat(descritor.capacidades().fazPontual()).isTrue();
            assertThat(descritor.capacidades().fazManifestacao()).isTrue();
            assertThat(descritor.capacidades().permiteRetrocesso()).isFalse();
        }
    }

    @Nested
    @DisplayName("manifestar")
    class Manifestar {

        @Test
        @DisplayName("não manifesta: o default da porta devolve Optional.empty()")
        void naoManifesta() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);

            Optional<ManifestarResultado> resultado = adapter.manifestar(
                    new ContextoConsulta(fonte, cnpj), "3".repeat(44), TipoManifestacao.CIENCIA);

            assertThat(resultado).isEmpty();
        }
    }

    @Nested
    @DisplayName("buscarLote")
    class BuscarLote {

        @Test
        @DisplayName("deve retornar documentos pre-configurados com desfecho Ok")
        void deveRetornarDocumentosComOk() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);

            Documento doc1 = documento(nsu(1), "RESUMO");
            Documento doc2 = documento(nsu(2), "COMPLETO");
            adapter.preCarregar(cnpj, List.of(doc1, doc2));

            ContextoConsulta ctx = new ContextoConsulta(fonte, cnpj);
            BuscarLoteResultado resultado = adapter.buscarLote(ctx, Cursor.inicial());

            assertThat(resultado.desfecho()).isInstanceOf(Desfecho.Ok.class);
            assertThat(resultado.documentos()).hasSize(2);
            assertThat(resultado.documentos().get(0).nsu()).isEqualTo(nsu(1));
            assertThat(resultado.documentos().get(1).nsu()).isEqualTo(nsu(2));
            assertThat(resultado.ultNsu()).isEqualTo(nsu(2));
            assertThat(resultado.temMais()).isFalse();
        }

        @Test
        @DisplayName("deve retornar Vazio quando nao ha documentos para o CNPJ")
        void deveRetornarVazioSemDocumentos() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);

            ContextoConsulta ctx = new ContextoConsulta(fonte, cnpj);
            BuscarLoteResultado resultado = adapter.buscarLote(ctx, Cursor.inicial());

            assertThat(resultado.desfecho()).isInstanceOf(Desfecho.Vazio.class);
            assertThat(resultado.documentos()).isEmpty();
            assertThat(resultado.ultNsu()).isEqualTo(nsu(0));
        }
    }

    @Nested
    @DisplayName("buscarUm")
    class BuscarUm {

        @Test
        @DisplayName("deve retornar documento quando NSU existe")
        void deveRetornarDocumentoQuandoNsuExiste() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);

            Documento doc = documento(nsu(5), "COMPLETO");
            adapter.preCarregar(cnpj, List.of(doc));

            BuscarUmResultado resultado = adapter.buscarUm(fonte, cnpj, nsu(5));

            assertThat(resultado.desfecho()).isInstanceOf(Desfecho.Ok.class);
            assertThat(resultado.documento()).isPresent();
            assertThat(resultado.documento().get().nsu()).isEqualTo(nsu(5));
        }

        @Test
        @DisplayName("buscarUm devolve o mesmo BlobRef do buscarLote")
        void buscarUmDevolveOMesmoBlobRefDoLote() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            BlobRef ref = new BlobRef("fake/7.xml", "a".repeat(64));
            Documento doc = new Documento(UUID.randomUUID(), fonte, cnpj, "55", nsu(7), Instant.EPOCH,
                    "COMPLETO", "COMPLETO", StatusNsu.BAIXADO, Optional.empty(), Optional.of(ref));
            adapter.preCarregar(cnpj, List.of(doc));

            Optional<BlobRef> doLote = adapter.buscarLote(new ContextoConsulta(fonte, cnpj), Cursor.inicial())
                    .documentos().get(0).blobRef();
            Optional<BlobRef> doUm = adapter.buscarUm(fonte, cnpj, nsu(7)).documento().orElseThrow().blobRef();

            assertThat(doLote).contains(ref);
            assertThat(doUm).isEqualTo(doLote);
        }

        @Test
        @DisplayName("deve retornar Vazio quando NSU nao existe")
        void deveRetornarVazioQuandoNsuNaoExiste() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);

            BuscarUmResultado resultado = adapter.buscarUm(fonte, cnpj, nsu(999));

            assertThat(resultado.desfecho()).isInstanceOf(Desfecho.Vazio.class);
            assertThat(resultado.documento()).isEmpty();
        }
    }

    @Nested
    @DisplayName("cursor (DA-19)")
    class CursorDoFake {

        @Test
        @DisplayName("retomada pelo proximoCursor so traz NSU maior")
        void retomadaPeloProximoCursorSoTrazNsuMaior() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            adapter.preCarregar(cnpj, List.of(
                    documento(nsu(1), "RESUMO"), documento(nsu(2), "RESUMO"), documento(nsu(3), "RESUMO")));
            ContextoConsulta ctx = new ContextoConsulta(fonte, cnpj);

            BuscarLoteResultado primeiro = adapter.buscarLote(ctx, Cursor.inicial());
            assertThat(primeiro.desfecho()).isInstanceOf(Desfecho.Ok.class);
            assertThat(primeiro.documentos()).hasSize(3);
            assertThat(primeiro.proximoCursor()).isEqualTo(new Cursor("3"));

            BuscarLoteResultado segundo = adapter.buscarLote(ctx, primeiro.proximoCursor());
            assertThat(segundo.desfecho()).isInstanceOf(Desfecho.Vazio.class);
            assertThat(segundo.documentos()).isEmpty();
            assertThat(segundo.ultNsu()).isEqualTo(nsu(3));
            assertThat(segundo.proximoCursor()).isEqualTo(new Cursor("3"));
        }

        @Test
        @DisplayName("cursor nao numerico e rejeitado")
        void cursorNaoNumericoEhRejeitado() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            ContextoConsulta ctx = new ContextoConsulta(fonte, cnpj);

            assertThatThrownBy(() -> adapter.buscarLote(ctx, new Cursor("abc")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    @DisplayName("desfecho programado")
    class DesfechoProgramado {

        @Test
        @DisplayName("desfecho programado nao avanca e pode ser removido")
        void desfechoProgramadoNaoAvanca() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            adapter.preCarregar(cnpj, List.of(documento(nsu(1), "RESUMO"), documento(nsu(2), "RESUMO")));
            ContextoConsulta ctx = new ContextoConsulta(fonte, cnpj);
            Cursor entrada = new Cursor("1");
            Desfecho falha = new Desfecho.IndisponivelTemporario(java.time.Duration.ofMinutes(5));

            adapter.programarDesfecho(cnpj, falha);
            BuscarLoteResultado r = adapter.buscarLote(ctx, entrada);
            assertThat(r.desfecho()).isEqualTo(falha);
            assertThat(r.documentos()).isEmpty();
            assertThat(r.proximoCursor()).isEqualTo(entrada);
            assertThat(r.ultNsu()).isEqualTo(nsu(1));
            assertThat(r.temMais()).isFalse();

            adapter.programarDesfecho(cnpj, null);
            BuscarLoteResultado normal = adapter.buscarLote(ctx, entrada);
            assertThat(normal.desfecho()).isInstanceOf(Desfecho.Ok.class);
            assertThat(normal.documentos()).hasSize(1);
        }

        @Test
        @DisplayName("programar Ok ou Vazio e rejeitado")
        void programarOkOuVazioEhRejeitado() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);

            assertThatThrownBy(() -> adapter.programarDesfecho(cnpj, new Desfecho.Ok()))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> adapter.programarDesfecho(cnpj, new Desfecho.Vazio()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // --- Helpers ---

    @Nested
    @DisplayName("paginação, cursores e modo estrito")
    class PaginacaoEEstrito {

        @Test
        @DisplayName("página com tamanho máximo marca temMais e avança só até o fim da página")
        void paginaComTamanhoMaximoMarcaTemMais() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte, null, 2);
            adapter.preCarregar(cnpj, List.of(documento(nsu(1), "X"), documento(nsu(2), "X"), documento(nsu(3), "X")));

            BuscarLoteResultado p1 = adapter.buscarLote(new ContextoConsulta(fonte, cnpj), Cursor.inicial());
            assertThat(p1.documentos()).hasSize(2);
            assertThat(p1.temMais()).isTrue();
            assertThat(p1.ultNsu()).isEqualTo(nsu(2));
            assertThat(p1.proximoCursor().token()).isEqualTo("2");

            BuscarLoteResultado p2 = adapter.buscarLote(new ContextoConsulta(fonte, cnpj), p1.proximoCursor());
            assertThat(p2.documentos()).hasSize(1);
            assertThat(p2.temMais()).isFalse();
        }

        @Test
        @DisplayName("registra os cursores recebidos por CNPJ, em ordem")
        void registraOsCursoresRecebidos() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            adapter.preCarregar(cnpj, List.of(documento(nsu(1), "X")));
            ContextoConsulta ctx = new ContextoConsulta(fonte, cnpj);

            BuscarLoteResultado r = adapter.buscarLote(ctx, Cursor.inicial());
            adapter.buscarLote(ctx, r.proximoCursor());

            assertThat(adapter.cursoresRecebidos(cnpj)).extracting(Cursor::token).containsExactly("", "1");
        }

        @Test
        @DisplayName("modo estrito: cursor menor que o maior já servido devolve LimiteAtingido(1h), simulando o 656")
        void modoEstritoDevolveLimiteSeCursorRecuar() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            adapter.modoEstrito(true);
            adapter.preCarregar(cnpj, List.of(documento(nsu(1), "X"), documento(nsu(2), "X")));
            ContextoConsulta ctx = new ContextoConsulta(fonte, cnpj);
            adapter.buscarLote(ctx, Cursor.inicial());

            BuscarLoteResultado r = adapter.buscarLote(ctx, new Cursor("1"));

            assertThat(r.desfecho()).isEqualTo(new Desfecho.LimiteAtingido(java.time.Duration.ofHours(1)));
            assertThat(r.documentos()).isEmpty();
        }

        @Test
        @DisplayName("modo estrito: o 21º pontual na mesma hora devolve LimiteAtingido(1h); passada a hora, volta a aceitar")
        void modoEstritoRecusaPontualAlemDe20PorHora() {
            RelogioAjustavel relogio = new RelogioAjustavel(Instant.parse("2026-12-16T10:00:00Z"));
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            adapter.usarRelogio(relogio);
            adapter.modoEstrito(true);
            adapter.preCarregar(cnpj, List.of(documento(nsu(1), "X"), documento(nsu(30), "X")));
            adapter.buscarLote(new ContextoConsulta(fonte, cnpj), Cursor.inicial());

            for (int i = 0; i < 20; i++) {
                assertThat(adapter.buscarUm(fonte, cnpj, nsu(2 + i)).desfecho()).isInstanceOf(Desfecho.Vazio.class);
                relogio.avancar(java.time.Duration.ofMinutes(1));
            }
            BuscarUmResultado vigesimoPrimeiro = adapter.buscarUm(fonte, cnpj, nsu(1));
            assertThat(vigesimoPrimeiro.desfecho())
                    .isEqualTo(new Desfecho.LimiteAtingido(java.time.Duration.ofHours(1)));
            assertThat(vigesimoPrimeiro.documento()).isEmpty();
            assertThat(adapter.buscarUm(fonte, new Cnpj("11222333000181"), nsu(1)).desfecho())
                    .as("o limite é por CNPJ consultado").isNotInstanceOf(Desfecho.LimiteAtingido.class);

            relogio.avancar(java.time.Duration.ofMinutes(41));
            assertThat(adapter.buscarUm(fonte, cnpj, nsu(1)).desfecho()).isInstanceOf(Desfecho.Ok.class);
        }

        @Test
        @DisplayName("modo estrito: pontual acima do maior NSU servido devolve IndisponivelDefinitivo (simula o 589)")
        void modoEstritoPontualAcimaDoMaiorServidoEhDefinitivo() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            adapter.modoEstrito(true);
            adapter.preCarregar(cnpj, List.of(documento(nsu(1), "X"), documento(nsu(5), "X")));
            adapter.buscarLote(new ContextoConsulta(fonte, cnpj), new Cursor("0"));

            assertThat(adapter.buscarUm(fonte, cnpj, nsu(6)).desfecho())
                    .isInstanceOf(Desfecho.IndisponivelDefinitivo.class);
            assertThat(adapter.buscarUm(fonte, cnpj, nsu(5)).desfecho()).isInstanceOf(Desfecho.Ok.class);

            FakeSourceAdapter permissivo = new FakeSourceAdapter(fonte);
            permissivo.preCarregar(cnpj, List.of(documento(nsu(5), "X")));
            assertThat(permissivo.buscarUm(fonte, cnpj, nsu(5)).desfecho())
                    .as("fora do modo estrito nada muda").isInstanceOf(Desfecho.Ok.class);
        }

        @Test
        @DisplayName("registra os NSUs pedidos em buscarUm por CNPJ, em ordem, inclusive os recusados")
        void registraNsusPontuaisPedidos() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            adapter.modoEstrito(true);

            adapter.buscarUm(fonte, cnpj, nsu(3));
            adapter.buscarUm(fonte, cnpj, nsu(1));

            assertThat(adapter.nsusPontuaisPedidos(cnpj)).containsExactly(nsu(3), nsu(1));
            assertThat(adapter.nsusPontuaisPedidos(new Cnpj("11222333000181"))).isEmpty();
        }

        @Test
        @DisplayName("NSU oculto no lote some do buscarLote e só é servido pelo buscarUm (buraco programado)")
        void ocultarNoLoteSoServePorPontual() {
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte);
            adapter.modoEstrito(true);
            adapter.preCarregar(cnpj, List.of(documento(nsu(1), "X"), documento(nsu(2), "X"), documento(nsu(3), "X")));
            adapter.ocultarNoLote(cnpj, nsu(2));

            BuscarLoteResultado lote = adapter.buscarLote(new ContextoConsulta(fonte, cnpj), Cursor.inicial());

            assertThat(lote.documentos()).extracting(Documento::nsu).containsExactly(nsu(1), nsu(3));
            assertThat(lote.ultNsu()).isEqualTo(nsu(3));
            BuscarUmResultado um = adapter.buscarUm(fonte, cnpj, nsu(2));
            assertThat(um.desfecho()).isInstanceOf(Desfecho.Ok.class);
            assertThat(um.documento()).map(Documento::nsu).hasValue(nsu(2));
        }

        @Test
        @DisplayName("pré-carregar com BlobStore grava os bytes antes de devolver, com blobRef e schema bruto")
        void preCarregarComBlobGravaAntesDeDevolver() {
            BlobStoreEmMemoria blobs = new BlobStoreEmMemoria();
            FakeSourceAdapter adapter = new FakeSourceAdapter(fonte, blobs, Integer.MAX_VALUE);
            byte[] xml = "<a/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            adapter.preCarregarXml(cnpj, nsu(5), "procNFe_v4.00", xml);

            Documento d = adapter.buscarLote(new ContextoConsulta(fonte, cnpj), Cursor.inicial()).documentos().get(0);

            assertThat(d.schema()).isEqualTo("procNFe_v4.00");
            assertThat(d.statusNsu()).isEqualTo(StatusNsu.BAIXADO);
            assertThat(blobs.ler(d.blobRef().orElseThrow())).hasValueSatisfying(b -> assertThat(b).isEqualTo(xml));
        }
    }

    /** Clock que só anda quando o teste manda. */
    private static final class RelogioAjustavel extends java.time.Clock {
        private Instant agora;

        RelogioAjustavel(Instant inicio) {
            this.agora = inicio;
        }

        void avancar(java.time.Duration d) {
            agora = agora.plus(d);
        }

        @Override
        public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
        }

        @Override
        public java.time.Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return agora;
        }
    }

    private static Nsu nsu(long valor) {
        return new Nsu(valor);
    }

    private static Documento documento(Nsu nsu, String tipoConteudo) {
        return new Documento(
                UUID.randomUUID(),
                null,
                null,
                null,
                nsu,
                Instant.now(),
                tipoConteudo,
                tipoConteudo,
                StatusNsu.BAIXADO,
                Optional.empty(),
                Optional.empty()
        );
    }
}
