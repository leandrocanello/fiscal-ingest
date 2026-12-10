package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.blob.BlobIndisponivelException;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.catalogo.*;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.ledger.LocalizadorLedger;
import br.com.doc.ingest.domain.model.*;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.parser.DfeAnalisado;
import br.com.doc.ingest.domain.parser.ParserDfe;
import br.com.doc.ingest.domain.parser.ResultadoParse;
import br.com.doc.ingest.worker.processador.ProcessadorColetado;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConsumidorDocsColetadosTest {

    private static final Cnpj CONSULTADO = new Cnpj("11111111000191");
    private static final ChaveColeta CHAVE_COLETA =
            new ChaveColeta(new FonteId("fake"), CONSULTADO, Ambiente.HOMOLOGACAO);
    private static final ChaveAcesso CHAVE = new ChaveAcesso("35261022222222000191550010000001231000001230");
    private static final byte[] XML = "<sintetico/>".getBytes(StandardCharsets.UTF_8);

    private final BlobStoreEmMemoria blobs = new BlobStoreEmMemoria();
    private final CodecDocsColetados codec = new CodecDocsColetados();
    private final List<RegistroArquivo> registros = new ArrayList<>();
    private final List<Long> tenants = new ArrayList<>(List.of(1L));
    private ResultadoParse parse = analisado();
    private OptionalLong ledgerId = OptionalLong.of(77L);
    private RuntimeException falhaCatalogo;

    private final ParserDfe parser = (schema, xml) -> parse;
    private final LocalizadorLedger localizador = (chave, nsu) -> ledgerId;
    private final Catalogo catalogo = new Catalogo() {
        @Override
        public ResultadoRegistro registrar(RegistroArquivo r) {
            if (falhaCatalogo != null) {
                throw falhaCatalogo;
            }
            registros.add(r);
            return new ResultadoRegistro(1L, 2L, true, false, true, true, r.vinculos());
        }

        @Override
        public Optional<FichaDocumento> consultar(long tenantId, ChaveAcesso chave) {
            var estado = new EstadoDocumento(new MetadadosDocumento(Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()),
                    SituacaoDocumento.SO_RESUMO, false);
            return Optional.of(new FichaDocumento(1L, tenantId, chave, estado,
                    List.of(new VinculoEmpresa(10L, Direcao.ENTRADA)), List.of(), Instant.EPOCH));
        }
    };
    private final CadastroEmpresas cadastro = new CadastroEmpresas() {
        @Override
        public List<Long> tenantsDoCnpjConsultado(Cnpj c, Ambiente a) {
            return tenants;
        }

        @Override
        public List<EmpresaDoTenant> empresasDoTenant(long t, Ambiente a) {
            return List.of();
        }
    };
    private final Quarentena quarentena = new Quarentena() {
        @Override
        public boolean abrir(long t, long a, MotivoQuarentena m) {
            return true;
        }

        @Override
        public int resolverDoDocumento(long t, long d) {
            return 0;
        }
    };
    private final ConsumidorDocsColetados consumidor = new ConsumidorDocsColetados(codec, localizador,
            new ProcessadorColetado(blobs, parser, catalogo, cadastro, quarentena));

    private static ResultadoParse analisado() {
        var meta = new MetadadosDocumento(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
        return new ResultadoParse.Analisado(new DfeAnalisado(CHAVE, meta, SituacaoDocumento.AUTORIZADA,
                TipoArquivo.COMPLETO, Optional.empty(), Optional.empty(),
                new CnpjsDoConteudo(Optional.empty(), Optional.empty(), Optional.empty(), List.of())));
    }

    private MensagemOutbox mensagem() {
        var blob = blobs.gravar("raw/x/1.xml", XML, Sha256.hex(XML));
        var doc = new Documento(java.util.UUID.randomUUID(), CHAVE_COLETA.fonte(), CONSULTADO, "55",
                new Nsu(5), Instant.parse("2026-11-12T10:00:00Z"), "COMPLETO", "procNFe_v4.00.xsd",
                StatusNsu.BAIXADO, Optional.empty(), Optional.of(blob));
        return codec.codificar(CHAVE_COLETA, doc);
    }

    @Test
    void resolveOLedgerEProcessa() {
        consumidor.publicar(mensagem());

        assertThat(registros).singleElement().satisfies(r ->
                assertThat(r.proveniencia().ledgerNsuId()).contains(77L));
    }

    @Test
    void semLinhaNoLedgerLancaRetentavel() {
        ledgerId = OptionalLong.empty();
        var m = mensagem();

        assertThatThrownBy(() -> consumidor.publicar(m)).isInstanceOf(RuntimeException.class);
        assertThat(registros).isEmpty();
    }

    @Test
    void semTenantSchemaDesconhecidoEInvalidoNaoLancam() {
        var m = mensagem();
        tenants.clear();
        consumidor.publicar(m);
        tenants.add(1L);
        parse = new ResultadoParse.Desconhecido();
        consumidor.publicar(m);
        parse = new ResultadoParse.Invalido("xml quebrado");
        consumidor.publicar(m);

        assertThat(registros).isEmpty();
    }

    @Test
    void blobIndisponivelEFalhaDeCatalogoLancam() {
        var m = mensagem();
        var outro = new MensagemOutbox("docs.coletados", "k", 1, "i", m.payloadJson()
                .replace("\"sha256\":\"" + Sha256.hex(XML) + "\"", "\"sha256\":\"" + Sha256.hex(new byte[]{1}) + "\""));
        assertThatThrownBy(() -> consumidor.publicar(outro)).isInstanceOf(BlobIndisponivelException.class);

        falhaCatalogo = new FalhaCatalogoException("40001");
        assertThatThrownBy(() -> consumidor.publicar(m)).isInstanceOf(FalhaCatalogoException.class);
    }

    @Test
    void ignoraOutrosTopicos() {
        consumidor.publicar(new MensagemOutbox("outro.topico", "k", 1, "i", "{}"));

        assertThat(registros).isEmpty();
    }

    @Test
    void falhaNaoEcoaPayload() {
        ledgerId = OptionalLong.empty();
        var m = mensagem();
        assertThatThrownBy(() -> consumidor.publicar(m)).satisfies(e -> {
            assertThat(e.getMessage()).doesNotContain(CONSULTADO.valor()).doesNotContain("raw/x");
        });

        var ruim = new MensagemOutbox("docs.coletados", "k", 1, "i", "{\"segredo\":\"abc123\"}");
        assertThatThrownBy(() -> consumidor.publicar(ruim)).satisfies(e ->
                assertThat(e.getMessage()).doesNotContain("abc123"));
    }
}
