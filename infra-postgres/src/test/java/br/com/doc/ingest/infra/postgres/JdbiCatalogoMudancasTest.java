package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.catalogo.Catalogo;
import br.com.doc.ingest.domain.catalogo.Confianca;
import br.com.doc.ingest.domain.catalogo.Direcao;
import br.com.doc.ingest.domain.catalogo.FalhaCatalogoException;
import br.com.doc.ingest.domain.catalogo.MetadadosDocumento;
import br.com.doc.ingest.domain.catalogo.OrigemArquivo;
import br.com.doc.ingest.domain.catalogo.ProvenienciaInformada;
import br.com.doc.ingest.domain.catalogo.RegistroArquivo;
import br.com.doc.ingest.domain.catalogo.ResultadoRegistro;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.catalogo.TipoArquivo;
import br.com.doc.ingest.domain.catalogo.VinculoEmpresa;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import br.com.doc.ingest.domain.model.Cnpj;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * O catálogo grava {@code catalogo.mudancas} no outbox na mesma transação do {@code registrar} (DA-76, ADR-015),
 * como usuário sem superuser (a RLS vale).
 */
class JdbiCatalogoMudancasTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final ChaveAcesso CHAVE = new ChaveAcesso("35260111222333000181550010000000011000000011");
    private static final Instant AGORA = Instant.parse("2026-11-02T15:00:00Z");
    private static final Instant RECEBIDO_EM = Instant.parse("2026-11-02T12:00:00Z");
    private static final BlobRef BLOB = new BlobRef("doc/1/55/2026/01/chave/completo.xml.gz", "a".repeat(64));
    private static final BlobRef BLOB_EVENTO = new BlobRef("doc/1/55/2026/01/chave/evento.xml.gz", "c".repeat(64));
    private static final MetadadosDocumento METADADOS = new MetadadosDocumento(
            Optional.of(1), Optional.of(123L), Optional.empty(), Optional.of(new Cnpj("11222333000181")),
            Optional.empty(), Optional.of(new BigDecimal("10.00")), Optional.of("4.00"));
    private static final MetadadosDocumento VAZIO = new MetadadosDocumento(Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

    private Jdbi admin;
    private Catalogo catalogo;
    private long tenant;
    private long empresaA;
    private long empresaB;

    @BeforeEach
    void prepara() {
        // Schema próprio: o trigger de falha não vaza para os outros testes.
        String schema = "jdbi_catalogo_mudancas_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        catalogo = new JdbiCatalogo(UsuarioAppCatalogo.jdbi(admin, schema), Clock.fixed(AGORA, ZoneOffset.UTC));
        tenant = admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('Escritório')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        empresaA = inserirEmpresa("11222333000181");
        empresaB = inserirEmpresa("11222333000262");
    }

    private long inserirEmpresa(String cnpj) {
        return admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, substr(:c, 1, 8), 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenant).bind("c", cnpj)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private static ProvenienciaInformada upload() {
        return new ProvenienciaInformada(
                OrigemArquivo.UPLOAD, Confianca.VALIDADO_ASSINATURA, Optional.empty(), Optional.of(9L), RECEBIDO_EM);
    }

    private static ProvenienciaInformada email() {
        return new ProvenienciaInformada(
                OrigemArquivo.EMAIL, Confianca.VALIDADO_ASSINATURA, Optional.empty(), Optional.of(10L), RECEBIDO_EM);
    }

    private RegistroArquivo completo(List<VinculoEmpresa> vinculos, ProvenienciaInformada proveniencia) {
        return new RegistroArquivo(tenant, CHAVE, METADADOS, SituacaoDocumento.AUTORIZADA, TipoArquivo.COMPLETO,
                Optional.empty(), Optional.empty(), BLOB, vinculos, proveniencia);
    }

    private RegistroArquivo evento() {
        return new RegistroArquivo(tenant, CHAVE, VAZIO, SituacaoDocumento.CANCELADA, TipoArquivo.EVENTO,
                Optional.of("110111"), Optional.of(1), BLOB_EVENTO, List.of(), upload());
    }

    private record Linha(String topico, String chave, long tenantId, long empresaId, long documentoId,
                         long arquivoId, String tipo, String ocorridoEm, String idempotencia) {
    }

    private List<Linha> mensagens() {
        return admin.withHandle(h -> h.createQuery("""
                        select topico, chave, chave_idempotencia,
                               (payload ->> 'tenant_id')::bigint as tenant_id,
                               (payload ->> 'empresa_id')::bigint as empresa_id,
                               (payload ->> 'documento_id')::bigint as documento_id,
                               (payload ->> 'arquivo_id')::bigint as arquivo_id,
                               payload ->> 'tipo' as tipo, payload ->> 'ocorrido_em' as ocorrido_em
                        from outbox order by id
                        """)
                .map((rs, ctx) -> new Linha(rs.getString("topico"), rs.getString("chave"), rs.getLong("tenant_id"),
                        rs.getLong("empresa_id"), rs.getLong("documento_id"), rs.getLong("arquivo_id"),
                        rs.getString("tipo"), rs.getString("ocorrido_em"), rs.getString("chave_idempotencia")))
                .list());
    }

    private long contar(String tabela) {
        return admin.withHandle(h -> h.createQuery("select count(*) from " + tabela).mapTo(Long.class).one());
    }

    @Test
    void documentoNovoComDuasEmpresasGravaDuasMensagens() {
        ResultadoRegistro r = catalogo.registrar(completo(List.of(
                new VinculoEmpresa(empresaA, Direcao.SAIDA), new VinculoEmpresa(empresaB, Direcao.ENTRADA)), upload()));

        assertThat(mensagens()).containsExactly(
                new Linha("catalogo.mudancas", Long.toString(empresaA), tenant, empresaA, r.documentoId(),
                        r.arquivoId(), "RECEBIDO", AGORA.toString(),
                        "catalogo:" + r.arquivoId() + ":" + empresaA + ":RECEBIDO"),
                new Linha("catalogo.mudancas", Long.toString(empresaB), tenant, empresaB, r.documentoId(),
                        r.arquivoId(), "RECEBIDO", AGORA.toString(),
                        "catalogo:" + r.arquivoId() + ":" + empresaB + ":RECEBIDO"));
    }

    @Test
    void eventoNoDocumentoGravaAtualizadoParaTodasAsEmpresasVinculadas() {
        catalogo.registrar(completo(List.of(
                new VinculoEmpresa(empresaA, Direcao.SAIDA), new VinculoEmpresa(empresaB, Direcao.ENTRADA)), upload()));

        ResultadoRegistro r = catalogo.registrar(evento());

        assertThat(mensagens()).hasSize(4);
        assertThat(mensagens().subList(2, 4))
                .extracting(Linha::empresaId, Linha::tipo, Linha::arquivoId)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(empresaA, "ATUALIZADO", r.arquivoId()),
                        org.assertj.core.groups.Tuple.tuple(empresaB, "ATUALIZADO", r.arquivoId()));
    }

    @Test
    void mesmoArquivoReenviadoNaoGravaMensagem() {
        var registro = completo(List.of(new VinculoEmpresa(empresaA, Direcao.SAIDA)), upload());
        catalogo.registrar(registro);

        catalogo.registrar(registro);

        assertThat(mensagens()).hasSize(1);
    }

    @Test
    void mesmaNotaPorDoisCanaisGeraUmRecebidoPorEmpresa() {
        var vinculos = List.of(new VinculoEmpresa(empresaA, Direcao.SAIDA), new VinculoEmpresa(empresaB, Direcao.ENTRADA));
        catalogo.registrar(completo(vinculos, upload()));

        catalogo.registrar(completo(vinculos, email()));

        assertThat(contar("documento")).isEqualTo(1);
        assertThat(contar("proveniencia")).isEqualTo(2);
        assertThat(mensagens()).extracting(Linha::empresaId, Linha::tipo).containsExactly(
                org.assertj.core.groups.Tuple.tuple(empresaA, "RECEBIDO"),
                org.assertj.core.groups.Tuple.tuple(empresaB, "RECEBIDO"));
    }

    @Test
    void quarentenaSemEmpresaNaoGravaMensagem() {
        catalogo.registrar(completo(List.of(), upload()));

        assertThat(contar("documento")).isEqualTo(1);
        assertThat(mensagens()).isEmpty();
    }

    @Test
    void falhaNoRegistroNaoDeixaMensagem() {
        admin.useHandle(h -> {
            h.execute("""
                    create function queda_simulada() returns trigger language plpgsql as $$
                    begin
                      raise exception 'queda simulada na proveniência';
                    end $$
                    """);
            h.execute("""
                    create trigger queda_simulada before insert on proveniencia
                    for each row execute function queda_simulada()
                    """);
        });

        assertThatThrownBy(() -> catalogo.registrar(
                completo(List.of(new VinculoEmpresa(empresaA, Direcao.SAIDA)), upload())))
                .isInstanceOf(FalhaCatalogoException.class);

        assertThat(contar("documento")).isZero();
        assertThat(contar("outbox")).isZero();
    }
}
