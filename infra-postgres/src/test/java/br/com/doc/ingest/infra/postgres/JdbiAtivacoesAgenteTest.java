package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacaoRegistrada;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.CredencialAgente;
import br.com.doc.ingest.domain.push.DadosAgente;
import br.com.doc.ingest.domain.push.FalhaAtivacaoException;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * {@code JdbiAtivacoesAgente} (DA-113, DA-114) contra Postgres real, como usuário sem superuser. A ativação não
 * conhece o tenant: passa pela função {@code ativar_agente} do papel {@code fiscal_ativador} (V28, molde da V21),
 * cujo único {@code UPDATE} garante o uso único do código.
 */
class JdbiAtivacoesAgenteTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final SecureRandom ALEATORIO = new SecureRandom();
    private static final Instant AGORA = Instant.parse("2026-12-16T12:00:00Z");
    private static final DadosAgente DADOS = new DadosAgente("servidor-erp", "windows", "1.0.0");

    private Jdbi admin;
    private Jdbi app;
    private AtivacoesAgente ativacoes;
    private long tenantA;
    private long tenantB;
    private long empresaA1;
    private long empresaA2;
    private long empresaB;

    @BeforeEach
    void prepara() {
        String schema = "ativacoes_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        ativacoes = new JdbiAtivacoesAgente(app, Clock.fixed(AGORA, ZoneOffset.UTC));
        tenantA = novoTenant();
        tenantB = novoTenant();
        empresaA1 = novaEmpresa(tenantA, "11222333000181");
        empresaA2 = novaEmpresa(tenantA, "44555666000181");
        empresaB = novaEmpresa(tenantB, "11444777000161");
    }

    private long novoTenant() {
        return admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private long novaEmpresa(long tenant, String cnpj) {
        return admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, :r, 'Empresa', 'EMPRESA', 'HOMOLOGACAO')")
                .bind("t", tenant).bind("c", cnpj).bind("r", cnpj.substring(0, 8))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private static String hashAleatorio() {
        byte[] b = new byte[32];
        ALEATORIO.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    private AgentePendente pendente(long tenant, Set<Long> empresas, String codigoHash) {
        return new AgentePendente(tenant, "agente do escritório", empresas, codigoHash,
                AGORA.plus(Duration.ofHours(24)), AtorAgente.OPERADOR);
    }

    private Map<String, Object> linhaAgente(long id) {
        return admin.withHandle(h -> h.createQuery("select * from agente where id = :id").bind("id", id).mapToMap().one());
    }

    private List<String> eventos(long agente) {
        return admin.withHandle(h -> h.createQuery("select tipo || ':' || ator from agente_evento "
                        + "where agente_id = :a order by id").bind("a", agente).mapTo(String.class).list());
    }

    private long conta(String tabela) {
        return admin.withHandle(h -> h.createQuery("select count(*) from " + tabela).mapTo(Long.class).one());
    }

    @Test
    void emitirGravaAgentePendenteVinculosEEvento() {
        String codigo = hashAleatorio();
        long id = ativacoes.emitir(pendente(tenantA, Set.of(empresaA1, empresaA2), codigo));

        Map<String, Object> linha = linhaAgente(id);
        assertThat(linha.get("tenant_id")).isEqualTo(tenantA);
        assertThat(linha.get("status")).isEqualTo("PENDENTE");
        assertThat(linha.get("codigo_ativacao_hash")).isEqualTo(codigo);
        assertThat(linha.get("credencial_hash")).isNull();
        assertThat(((java.sql.Timestamp) linha.get("codigo_expira_em")).toInstant())
                .isEqualTo(AGORA.plus(Duration.ofHours(24)));
        List<Long> vinculos = admin.withHandle(h -> h.createQuery("select empresa_id from agente_empresa "
                + "where agente_id = :a and tenant_id = :t order by empresa_id")
                .bind("a", id).bind("t", tenantA).mapTo(Long.class).list());
        assertThat(vinculos).containsExactlyInAnyOrder(empresaA1, empresaA2);
        assertThat(eventos(id)).containsExactly("CODIGO_EMITIDO:OPERADOR");
    }

    @Test
    void empresaDeOutroTenantFalhaSemCausaENadaEGravado() {
        String codigo = hashAleatorio();

        FalhaAtivacaoException e = catchThrowableOfType(FalhaAtivacaoException.class,
                () -> ativacoes.emitir(pendente(tenantA, Set.of(empresaA1, empresaB), codigo)));

        assertThat(e).isNotNull().hasNoCause();
        assertThat(e.getMessage()).doesNotContain(codigo);
        assertThat(conta("agente")).isZero();
        assertThat(conta("agente_empresa")).isZero();
        assertThat(conta("agente_evento")).isZero();
    }

    @Test
    void ativarComOHashCertoAtivaEOTokenPassaAAutenticar() {
        String codigo = hashAleatorio();
        long id = ativacoes.emitir(pendente(tenantA, Set.of(empresaA1, empresaA2), codigo));
        CredencialAgente credencial = CredencialAgente.gerar(ALEATORIO);

        Optional<AtivacaoRegistrada> r = ativacoes.ativar(codigo, credencial.hash(), DADOS, AGORA.plusSeconds(60));

        assertThat(r).isPresent();
        assertThat(r.get().tenantId()).isEqualTo(tenantA);
        assertThat(r.get().agenteId()).isEqualTo(id);
        assertThat(r.get().empresas()).containsExactlyInAnyOrder(new Cnpj("11222333000181"), new Cnpj("44555666000181"));
        Map<String, Object> linha = linhaAgente(id);
        assertThat(linha.get("status")).isEqualTo("ATIVO");
        assertThat(linha.get("credencial_hash")).isEqualTo(credencial.hash());
        assertThat(linha.get("codigo_ativacao_hash")).isNull();
        assertThat(linha.get("so")).isEqualTo("windows");
        assertThat(linha.get("versao")).isEqualTo("1.0.0");
        assertThat(((java.sql.Timestamp) linha.get("ativado_em")).toInstant()).isEqualTo(AGORA.plusSeconds(60));
        assertThat(eventos(id)).containsExactly("CODIGO_EMITIDO:OPERADOR", "ATIVADO:AGENTE");
        assertThat(new JdbiAutenticadorIngestao(app).autenticar(credencial.token()))
                .contains(OrigemAutenticada.agente(tenantA, id));
    }

    @Test
    void codigoExpiradoJaUsadoOuDesconhecidoDaVazio() {
        String codigo = hashAleatorio();
        long id = ativacoes.emitir(pendente(tenantA, Set.of(empresaA1), codigo));
        Instant depoisDaValidade = AGORA.plus(Duration.ofHours(24));

        assertThat(ativacoes.ativar(codigo, hashAleatorio(), DADOS, depoisDaValidade)).isEmpty();
        assertThat(ativacoes.ativar(hashAleatorio(), hashAleatorio(), DADOS, AGORA)).isEmpty();
        assertThat(ativacoes.ativar(codigo, hashAleatorio(), DADOS, AGORA)).isPresent();
        assertThat(ativacoes.ativar(codigo, hashAleatorio(), DADOS, AGORA)).isEmpty();
        assertThat(eventos(id)).containsExactly("CODIGO_EMITIDO:OPERADOR", "ATIVADO:AGENTE");
    }

    @Test
    void revogadoNaoAutenticaMais() {
        String codigo = hashAleatorio();
        long id = ativacoes.emitir(pendente(tenantA, Set.of(empresaA1), codigo));
        CredencialAgente credencial = CredencialAgente.gerar(ALEATORIO);
        ativacoes.ativar(codigo, credencial.hash(), DADOS, AGORA);

        assertThat(ativacoes.revogar(tenantA, id, AtorAgente.OPERADOR, AGORA.plusSeconds(5))).isTrue();

        assertThat(new JdbiAutenticadorIngestao(app).autenticar(credencial.token())).isEmpty();
        Map<String, Object> linha = linhaAgente(id);
        assertThat(linha.get("status")).isEqualTo("REVOGADO");
        assertThat(((java.sql.Timestamp) linha.get("revogado_em")).toInstant()).isEqualTo(AGORA.plusSeconds(5));
        assertThat(eventos(id)).containsExactly("CODIGO_EMITIDO:OPERADOR", "ATIVADO:AGENTE", "REVOGADO:OPERADOR");
        assertThat(ativacoes.revogar(tenantA, id, AtorAgente.OPERADOR, AGORA.plusSeconds(6))).isFalse();
        assertThat(eventos(id)).hasSize(3);
    }

    @Test
    void revogarPendenteImpedeAAtivacao() {
        String codigo = hashAleatorio();
        long id = ativacoes.emitir(pendente(tenantA, Set.of(empresaA1), codigo));

        assertThat(ativacoes.revogar(tenantA, id, AtorAgente.SISTEMA, AGORA)).isTrue();

        assertThat(ativacoes.ativar(codigo, hashAleatorio(), DADOS, AGORA)).isEmpty();
        assertThat(linhaAgente(id).get("codigo_ativacao_hash")).isNull();
        assertThat(eventos(id)).containsExactly("CODIGO_EMITIDO:OPERADOR", "REVOGADO:SISTEMA");
    }

    @Test
    void revogarAgenteDeOutroTenantDevolveFalse() {
        long id = ativacoes.emitir(pendente(tenantA, Set.of(empresaA1), hashAleatorio()));

        assertThat(ativacoes.revogar(tenantB, id, AtorAgente.OPERADOR, AGORA)).isFalse();
        assertThat(linhaAgente(id).get("status")).isEqualTo("PENDENTE");
        assertThat(eventos(id)).containsExactly("CODIGO_EMITIDO:OPERADOR");
    }

    @Test
    void oitoAtivacoesConcorrentesDoMesmoCodigoUmaVence() throws Exception {
        String codigo = hashAleatorio();
        long id = ativacoes.emitir(pendente(tenantA, Set.of(empresaA1), codigo));
        int n = 8;
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Optional<AtivacaoRegistrada>>> futuros = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(n)) {
            for (int i = 0; i < n; i++) {
                String credencialHash = hashAleatorio();
                Callable<Optional<AtivacaoRegistrada>> tarefa = () -> {
                    largada.await();
                    return ativacoes.ativar(codigo, credencialHash, DADOS, AGORA);
                };
                futuros.add(pool.submit(tarefa));
            }
            largada.countDown();
            long vencedores = 0;
            for (Future<Optional<AtivacaoRegistrada>> f : futuros) {
                vencedores += f.get().isPresent() ? 1 : 0;
            }
            assertThat(vencedores).isEqualTo(1);
        }
        assertThat(eventos(id)).containsExactly("CODIGO_EMITIDO:OPERADOR", "ATIVADO:AGENTE");
    }

    @Test
    void papelDaAppNaoAtivaDiretoNemGravaCredencial() {
        long id = ativacoes.emitir(pendente(tenantA, Set.of(empresaA1), hashAleatorio()));
        boolean podeAtivar = admin.withHandle(h -> h.createQuery(
                "select has_column_privilege('fiscal_app', 'agente', 'credencial_hash', 'UPDATE')").mapTo(Boolean.class).one());

        assertThat(podeAtivar).isFalse();
        assertThat(linhaAgente(id).get("status")).isEqualTo("PENDENTE");
    }

    @Test
    void falhaDoBancoNaoEcoaHashes() {
        PGSimpleDataSource fora = new PGSimpleDataSource();
        fora.setUrl("jdbc:postgresql://127.0.0.1:1/inexistente");
        fora.setConnectTimeout(1);
        AtivacoesAgente semBanco = new JdbiAtivacoesAgente(Jdbi.create((DataSource) fora), Clock.systemUTC());
        String codigo = hashAleatorio();
        String credencial = hashAleatorio();

        FalhaAtivacaoException e = catchThrowableOfType(FalhaAtivacaoException.class,
                () -> semBanco.ativar(codigo, credencial, DADOS, AGORA));

        StringWriter pilha = new StringWriter();
        e.printStackTrace(new PrintWriter(pilha));
        assertThat(e).hasNoCause();
        assertThat(pilha.toString()).doesNotContain(codigo).doesNotContain(credencial);
        assertThat(catchThrowableOfType(FalhaAtivacaoException.class,
                () -> semBanco.revogar(tenantA, 1, AtorAgente.OPERADOR, AGORA))).hasNoCause();
    }
}
