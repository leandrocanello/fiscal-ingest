package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.catalogo.ArquivoFicha;
import br.com.doc.ingest.domain.catalogo.Direcao;
import br.com.doc.ingest.domain.catalogo.FichaDocumento;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.catalogo.TipoArquivo;
import br.com.doc.ingest.domain.catalogo.VinculoEmpresa;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.worker.coleta.ResultadoColeta;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static br.com.doc.ingest.worker.ponta.MontagemPontaAPonta.AMBIENTE;
import static br.com.doc.ingest.worker.ponta.MontagemPontaAPonta.FONTE;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.chave;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.procNFe;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.resNFe;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fecha o DoD da Fase 3 em modo local (E3-S08): claim → coletor (fake) → ledger/CAS/outbox → relay → processor →
 * catálogo e quarentena. Uma empresa (certificado próprio) e o escritório (autXML). XML e CNPJs sintéticos.
 */
class PontaAPontaLocalTest {

    private static final Cnpj EMPRESA = new Cnpj("55555555000191");
    private static final Cnpj ESCRITORIO = new Cnpj("44444444000191");
    private static final Cnpj CLIENTE_NAO_CADASTRADO = new Cnpj("11111111000191");
    private static final Cnpj FORNECEDOR = new Cnpj("66666666000191");
    private static final Cnpj TERCEIRO = new Cnpj("77777777000191");

    private MontagemPontaAPonta m;
    private long tenant;
    private long idEmpresa;
    private String chaveN1;
    private String chaveN2;
    private String chaveN3;

    @BeforeEach
    void prepara() {
        // recuperação de buracos ligada (E3-S11); sem buraco no lote, ela não faz consulta pontual
        m = new MontagemPontaAPonta(new BlobStoreEmMemoria(), null, PoliticaRecuperacao.PADRAO.comLigada(true), null);
        tenant = m.tenant();
        idEmpresa = m.empresa(tenant, EMPRESA, "EMPRESA");
        m.empresa(tenant, ESCRITORIO, "ESCRITORIO");
        m.cadastrarColeta(EMPRESA);
        m.cadastrarColeta(ESCRITORIO);

        chaveN1 = chave(FORNECEDOR, 1);
        chaveN2 = chave(EMPRESA, 2);
        chaveN3 = chave(CLIENTE_NAO_CADASTRADO, 3);
        m.fake.preCarregarXml(EMPRESA, new Nsu(1), "resNFe_v1.01.xsd", resNFe(chaveN1, FORNECEDOR));
        m.fake.preCarregarXml(EMPRESA, new Nsu(2), "procNFe_v4.00.xsd", procNFe(chaveN1, FORNECEDOR, EMPRESA, List.of()));
        m.fake.preCarregarXml(ESCRITORIO, new Nsu(1), "procNFe_v4.00.xsd",
                procNFe(chaveN2, EMPRESA, TERCEIRO, List.of(ESCRITORIO)));
        m.fake.preCarregarXml(ESCRITORIO, new Nsu(2), "procNFe_v4.00.xsd",
                procNFe(chaveN3, CLIENTE_NAO_CADASTRADO, TERCEIRO, List.of(ESCRITORIO)));
    }

    private void primeiroCiclo() {
        assertThat(m.ciclo()).hasSize(2).allSatisfy(r -> assertThat(r).isInstanceOf(ResultadoColeta.Concluida.class));
        m.relay.publicarPendentes();
    }

    private FichaDocumento ficha(String chave) {
        return m.catalogo.consultar(tenant, new ChaveAcesso(chave)).orElseThrow();
    }

    @Test
    void resumoECompletoViramUmDocumento() {
        primeiroCiclo();

        FichaDocumento ficha = ficha(chaveN1);
        assertThat(ficha.estado().situacao()).isEqualTo(SituacaoDocumento.AUTORIZADA);
        assertThat(ficha.arquivos()).extracting(ArquivoFicha::tipo)
                .containsExactlyInAnyOrder(TipoArquivo.RESUMO, TipoArquivo.COMPLETO);
        assertThat(ficha.vinculos()).containsExactly(new VinculoEmpresa(idEmpresa, Direcao.ENTRADA));
    }

    @Test
    void saidaPeloAutXmlDoEscritorioVaiParaAEmpresa() {
        primeiroCiclo();

        assertThat(ficha(chaveN2).vinculos()).containsExactly(new VinculoEmpresa(idEmpresa, Direcao.SAIDA));
    }

    @Test
    void clienteNaoCadastradoFicaEmQuarentena() {
        primeiroCiclo();

        assertThat(ficha(chaveN3).vinculos()).isEmpty();
        assertThat(m.escalar(
                "select count(*) from quarentena where resolvido_em is null and motivo = 'SEM_EMPRESA'")).isEqualTo(1);
    }

    @Test
    void provenienciaApontaParaALinhaDoLedger() {
        primeiroCiclo();

        long total = m.escalar("""
                select count(*) from proveniencia p
                join arquivo a on a.id = p.arquivo_id
                join ledger_nsu l on l.id = p.ledger_nsu_id
                where l.blob_ref is not null and l.sha256 = a.sha256
                """);
        assertThat(total).isEqualTo(m.contar("proveniencia")).isPositive();
        assertThat(m.contar("proveniencia")).isEqualTo(4);
    }

    @Test
    void cursoresEUltNsuAvancam() {
        primeiroCiclo();

        assertThat(m.estado.carregar(new ChaveColeta(FONTE, EMPRESA, AMBIENTE)).orElseThrow().ultNsu())
                .isEqualTo(new Nsu(2));
        var posicaoO = m.estado.carregar(new ChaveColeta(FONTE, ESCRITORIO, AMBIENTE)).orElseThrow();
        assertThat(posicaoO.ultNsu()).isEqualTo(new Nsu(2));
        assertThat(posicaoO.cursor()).isEqualTo(new Cursor("2"));
        assertThat(m.contar("ledger_nsu")).isEqualTo(4);
    }

    @Test
    void outboxTodoPublicado() {
        primeiroCiclo();

        // só docs.coletados: desde a E5-S04 o catálogo também grava catalogo.mudancas no outbox (DA-87)
        assertThat(m.escalar("select count(*) from outbox where topico = 'docs.coletados'")).isEqualTo(4);
        assertThat(m.escalar("select count(*) from outbox where publicado_em is null")).isZero();
    }

    @Test
    void segundoCicloSemNovidadeBloqueiaENaoDuplica() {
        primeiroCiclo();
        long[] antes = contagens();

        m.clock.avancar(Duration.ofMinutes(2));
        var segundo = m.ciclo();
        m.relay.publicarPendentes();

        assertThat(segundo).hasSize(2).allSatisfy(r -> assertThat(r).isInstanceOf(ResultadoColeta.Vazia.class));
        assertThat(contagens()).containsExactly(antes);
        assertThat(m.escalar("select count(*) from estado_coleta where bloqueado_ate = timestamptz '"
                + m.clock.instant().plus(Duration.ofHours(1)) + "'")).isEqualTo(2);
    }

    @Test
    void nenhumConsumoIndevidoEmDoisCiclos() {
        primeiroCiclo();
        m.clock.avancar(Duration.ofMinutes(2));
        List<ResultadoColeta> segundo = m.ciclo();

        assertThat(segundo).noneMatch(r -> r instanceof ResultadoColeta.LimiteAtingido);
        for (Cnpj cnpj : List.of(EMPRESA, ESCRITORIO)) {
            List<Long> cursores = m.fake.cursoresRecebidos(cnpj).stream()
                    .map(c -> c.token().isEmpty() ? 0L : Long.parseLong(c.token())).toList();
            assertThat(cursores).isSorted();
            assertThat(cursores).hasSize(2);
        }
    }

    @Test
    void buracoNoLoteViraDocumentoNoCatalogo() {
        // E3-S11: o lote "pula" o NSU 3, que só é servido por consNSU no ciclo seguinte
        String chaveN4 = chave(FORNECEDOR, 4);
        String chaveN5 = chave(FORNECEDOR, 5);
        m.fake.preCarregarXml(EMPRESA, new Nsu(3), "procNFe_v4.00.xsd", procNFe(chaveN4, FORNECEDOR, EMPRESA, List.of()));
        m.fake.preCarregarXml(EMPRESA, new Nsu(4), "procNFe_v4.00.xsd", procNFe(chaveN5, FORNECEDOR, EMPRESA, List.of()));
        m.fake.ocultarNoLote(EMPRESA, new Nsu(3));

        primeiroCiclo();
        assertThat(m.catalogo.consultar(tenant, new ChaveAcesso(chaveN4))).isEmpty();
        var antes = m.estado.carregar(new ChaveColeta(FONTE, EMPRESA, AMBIENTE)).orElseThrow();
        assertThat(antes.ultNsu()).isEqualTo(new Nsu(4));

        m.clock.avancar(Duration.ofHours(2));
        m.ciclo();
        m.relay.publicarPendentes();

        FichaDocumento ficha = ficha(chaveN4);
        assertThat(ficha.estado().situacao()).isEqualTo(SituacaoDocumento.AUTORIZADA);
        assertThat(ficha.vinculos()).containsExactly(new VinculoEmpresa(idEmpresa, Direcao.ENTRADA));
        assertThat(m.fake.nsusPontuaisPedidos(EMPRESA)).containsExactly(new Nsu(3));
        assertThat(m.escalar("""
                select count(*) from proveniencia p
                join arquivo a on a.id = p.arquivo_id
                join documento d on d.id = a.documento_id
                join ledger_nsu l on l.id = p.ledger_nsu_id
                join ledger_tentativa t on t.id = l.tentativa_id
                where d.chave_acesso = '%s' and l.nsu = 3 and l.sha256 = a.sha256
                  and t.tipo = 'CONS_NSU' and t.nsu_pedido = 3""".formatted(chaveN4))).isEqualTo(1);
        // inv. 1: a recuperação não mexeu no cursor
        assertThat(m.estado.carregar(new ChaveColeta(FONTE, EMPRESA, AMBIENTE)).orElseThrow().ultNsu())
                .isEqualTo(new Nsu(4));
        assertThat(m.escalar("select count(*) from outbox where publicado_em is null")).isZero();
    }

    private long[] contagens() {
        return new long[] {m.contar("ledger_nsu"), m.contar("outbox"), m.contar("documento"), m.contar("arquivo"),
                m.contar("proveniencia"), m.contar("documento_empresa"), m.contar("quarentena")};
    }
}
