package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.catalogo.Catalogo;
import br.com.doc.ingest.domain.catalogo.ChaveSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.Confianca;
import br.com.doc.ingest.domain.catalogo.ConsultaChavesSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.Direcao;
import br.com.doc.ingest.domain.catalogo.MetadadosDocumento;
import br.com.doc.ingest.domain.catalogo.OrigemArquivo;
import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import br.com.doc.ingest.domain.catalogo.ProvenienciaInformada;
import br.com.doc.ingest.domain.catalogo.RegistroArquivo;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.catalogo.TipoArquivo;
import br.com.doc.ingest.domain.catalogo.VinculoEmpresa;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import br.com.doc.ingest.domain.model.FixturesFiscais;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Consulta "chaves de saída sem XML" (DA-104) contra Postgres real, como usuário sem superuser. */
class JdbiChavesSaidaSemXmlTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final AtomicInteger BLOBS = new AtomicInteger();
    private static final String CNPJ_A = "11222333000181";
    private static final String CNPJ_A2 = "11222333000262";
    private static final Instant AGORA = Instant.parse("2026-11-02T15:00:00Z");
    private static final Instant DEPOIS = AGORA.plusSeconds(3600);
    private static final MetadadosDocumento VAZIO = new MetadadosDocumento(Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

    private Jdbi admin;
    private Catalogo catalogo;
    private Catalogo catalogoDepois;
    private ConsultaChavesSaidaSemXml consulta;
    private long tenant;
    private long empresa;
    private long empresa2;
    private long ledgerNsu;

    @BeforeEach
    void prepara() {
        String schema = "chaves_saida_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        Jdbi app = UsuarioAppCatalogo.jdbi(admin, schema);
        catalogo = new JdbiCatalogo(app, Clock.fixed(AGORA, ZoneOffset.UTC));
        catalogoDepois = new JdbiCatalogo(app, Clock.fixed(DEPOIS, ZoneOffset.UTC));
        consulta = new JdbiChavesSaidaSemXml(app);
        tenant = admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('A')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        empresa = inserirEmpresa(CNPJ_A);
        empresa2 = inserirEmpresa(CNPJ_A2);
        ledgerNsu = admin.withHandle(h -> h.createUpdate("insert into ledger_nsu "
                        + "(fonte, cnpj_consultado, ambiente, nsu, status, recebido_em) "
                        + "values ('nfe-an', :c, 'PRODUCAO', 1, 'EVENTO', now())")
                .bind("c", CNPJ_A).executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private long inserirEmpresa(String cnpj) {
        return admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, substr(:c, 1, 8), 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenant).bind("c", cnpj)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private static ChaveAcesso chave(String cnpjEmitente, int serie, long numero) {
        return new ChaveAcesso(FixturesFiscais.chave("352601" + cnpjEmitente + "55"
                + String.format("%03d%09d", serie, numero) + "1" + "00000001"));
    }

    private static BlobRef blob() {
        String sha = String.format("%064x", BLOBS.incrementAndGet());
        return new BlobRef("doc/" + sha, sha);
    }

    private ProvenienciaInformada oficial() {
        return new ProvenienciaInformada(OrigemArquivo.DFE_AN, Confianca.OFICIAL, Optional.of(ledgerNsu),
                Optional.empty(), AGORA);
    }

    private static ProvenienciaInformada push(Confianca confianca) {
        OrigemArquivo origem = confianca == Confianca.DECLARADO ? OrigemArquivo.UPLOAD : OrigemArquivo.AGENTE;
        return new ProvenienciaInformada(origem, confianca, Optional.empty(), Optional.of(9L), DEPOIS);
    }

    /** Evento de saída (CC-e ou cancelamento) que o AN devolve à emitente, sem XML. */
    private long eventoDeSaida(Catalogo cat, ChaveAcesso chave, long empresaId, SituacaoDocumento situacao) {
        String tipo = situacao == SituacaoDocumento.CANCELADA ? "110111" : "110110";
        return cat.registrar(new RegistroArquivo(tenant, chave, VAZIO, situacao, TipoArquivo.EVENTO,
                Optional.of(tipo), Optional.of(1), blob(),
                List.of(new VinculoEmpresa(empresaId, Direcao.SAIDA)), oficial())).documentoId();
    }

    private void completo(ChaveAcesso chave, ProvenienciaInformada proveniencia) {
        catalogoDepois.registrar(new RegistroArquivo(tenant, chave, VAZIO, SituacaoDocumento.AUTORIZADA,
                TipoArquivo.COMPLETO, Optional.empty(), Optional.empty(), blob(), List.of(), proveniencia));
    }

    private List<ChaveSaidaSemXml> tudo(long empresaId) {
        return consulta.listar(tenant, empresaId, Optional.empty(), PaginaChavesSaida.LIMITE_MAXIMO).itens();
    }

    @Test
    void listaSaidaSemCompleto() {
        ChaveAcesso chave = chave(CNPJ_A, 7, 4321);
        long doc = eventoDeSaida(catalogo, chave, empresa, SituacaoDocumento.SO_CHAVE);

        PaginaChavesSaida pagina = consulta.listar(tenant, empresa, Optional.empty(), 10);

        assertThat(pagina.itens()).containsExactly(
                ChaveSaidaSemXml.daChave(doc, chave, SituacaoDocumento.SO_CHAVE, AGORA, false));
        assertThat(pagina.itens().getFirst().serie()).isEqualTo(7);
        assertThat(pagina.itens().getFirst().numero()).isEqualTo(4321L);
        assertThat(pagina.proximoApos()).isEmpty();
    }

    @Test
    void naoListaQuemTemCompletoConfiavel() {
        ChaveAcesso agente = chave(CNPJ_A, 1, 1);
        ChaveAcesso oficial = chave(CNPJ_A, 1, 2);
        eventoDeSaida(catalogo, agente, empresa, SituacaoDocumento.SO_CHAVE);
        eventoDeSaida(catalogo, oficial, empresa, SituacaoDocumento.SO_CHAVE);

        completo(agente, push(Confianca.VALIDADO_ASSINATURA));
        completo(oficial, new ProvenienciaInformada(OrigemArquivo.DFE_AN, Confianca.OFICIAL, Optional.of(ledgerNsu),
                Optional.empty(), DEPOIS));

        assertThat(tudo(empresa)).isEmpty();
    }

    @Test
    void completoSoDeclaradoContinuaNaListaComMarca() {
        ChaveAcesso chave = chave(CNPJ_A, 1, 1);
        long doc = eventoDeSaida(catalogo, chave, empresa, SituacaoDocumento.SO_CHAVE);

        completo(chave, push(Confianca.DECLARADO));

        assertThat(tudo(empresa)).containsExactly(
                ChaveSaidaSemXml.daChave(doc, chave, SituacaoDocumento.SO_CHAVE, AGORA, true));
    }

    @Test
    void canceladaSemXmlContinuaNaLista() {
        ChaveAcesso chave = chave(CNPJ_A, 1, 1);
        long doc = eventoDeSaida(catalogo, chave, empresa, SituacaoDocumento.CANCELADA);

        assertThat(tudo(empresa)).containsExactly(
                ChaveSaidaSemXml.daChave(doc, chave, SituacaoDocumento.CANCELADA, AGORA, false));
    }

    @Test
    void naoListaEntrada() {
        ChaveAcesso chave = chave(FixturesFiscais.cnpj("998887770001"), 1, 1);
        catalogo.registrar(new RegistroArquivo(tenant, chave, VAZIO, SituacaoDocumento.SO_RESUMO,
                TipoArquivo.RESUMO, Optional.empty(), Optional.empty(), blob(),
                List.of(new VinculoEmpresa(empresa, Direcao.ENTRADA)), oficial()));

        assertThat(tudo(empresa)).isEmpty();
        assertThat(consulta.contar(tenant, empresa)).isZero();
    }

    @Test
    void naoListaOutraEmpresaDoMesmoTenant() {
        ChaveAcesso daA = chave(CNPJ_A, 1, 1);
        ChaveAcesso daA2 = chave(CNPJ_A2, 1, 1);
        long docA = eventoDeSaida(catalogo, daA, empresa, SituacaoDocumento.SO_CHAVE);
        long docA2 = eventoDeSaida(catalogo, daA2, empresa2, SituacaoDocumento.SO_CHAVE);

        assertThat(tudo(empresa)).extracting(ChaveSaidaSemXml::documentoId).containsExactly(docA);
        assertThat(tudo(empresa2)).extracting(ChaveSaidaSemXml::documentoId).containsExactly(docA2);
    }

    @Test
    void paginacaoPorCursorNaoRepeteNemPula() {
        List<Long> esperados = new ArrayList<>();
        for (int n = 1; n <= 7; n++) {
            esperados.add(eventoDeSaida(catalogo, chave(CNPJ_A, 1, n), empresa, SituacaoDocumento.SO_CHAVE));
        }
        // um com XML confiável no meio não pode abrir buraco nem repetir na paginação
        completo(chave(CNPJ_A, 1, 4), push(Confianca.VALIDADO_ASSINATURA));
        esperados.remove(3);

        List<Long> lidos = new ArrayList<>();
        Optional<Long> cursor = Optional.empty();
        int paginas = 0;
        do {
            PaginaChavesSaida pagina = consulta.listar(tenant, empresa, cursor, 2);
            assertThat(pagina.itens()).hasSizeLessThanOrEqualTo(2);
            pagina.itens().forEach(i -> lidos.add(i.documentoId()));
            cursor = pagina.proximoApos();
            paginas++;
        } while (cursor.isPresent() && paginas < 10);

        assertThat(lidos).containsExactlyElementsOf(esperados);
        assertThat(paginas).isEqualTo(3);
    }

    @Test
    void contarBateComListar() {
        for (int n = 1; n <= 5; n++) {
            eventoDeSaida(catalogo, chave(CNPJ_A, 2, n), empresa, SituacaoDocumento.SO_CHAVE);
        }
        completo(chave(CNPJ_A, 2, 2), push(Confianca.VALIDADO_ASSINATURA));
        completo(chave(CNPJ_A, 2, 3), push(Confianca.DECLARADO));

        assertThat(consulta.contar(tenant, empresa)).isEqualTo(tudo(empresa).size()).isEqualTo(4);
    }

    @Test
    void conhecidaDesdeEhOPrimeiroArquivo() {
        ChaveAcesso chave = chave(CNPJ_A, 1, 1);
        eventoDeSaida(catalogo, chave, empresa, SituacaoDocumento.SO_CHAVE);
        eventoDeSaida(catalogoDepois, chave, empresa, SituacaoDocumento.CANCELADA);

        assertThat(tudo(empresa)).singleElement().satisfies(i -> {
            assertThat(i.conhecidaDesde()).isEqualTo(AGORA);
            assertThat(i.situacao()).isEqualTo(SituacaoDocumento.CANCELADA);
        });
    }

    @Test
    void limiteForaDaFaixaEhRecusado() {
        assertThatThrownBy(() -> consulta.listar(tenant, empresa, Optional.empty(), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> consulta.listar(tenant, empresa, Optional.empty(), PaginaChavesSaida.LIMITE_MAXIMO + 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
