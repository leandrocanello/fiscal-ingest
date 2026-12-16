package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.CredencialAgente;
import br.com.doc.ingest.domain.push.DadosAgente;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.ShrinkingMode;
import net.jqwik.api.lifecycle.BeforeTry;
import org.jdbi.v3.core.Jdbi;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Propriedade do ciclo de vida do agente (E5-S09; inv. 6, 9, 12 por analogia): em qualquer sequência
 * intercalada de emitir, ativar (com código certo ou errado), revogar e autenticar, cada código ativa no
 * máximo uma vez, só agente {@code ATIVO} autentica e a trilha {@code agente_evento} bate com as transições
 * que o modelo viu acontecer.
 *
 * <p>{@code ShrinkingMode.FULL}: mesma razão do {@code CatalogoPropriedadesTest} (evita shrinking em
 * segundo plano disputando o schema).
 */
class AtivacaoAgentePropriedadesTest extends PostgresTestBase {

    private static final String SCHEMA = "ativacao_propriedades";
    private static final Instant AGORA = Instant.parse("2026-12-16T12:00:00Z");
    private static final DadosAgente DADOS = new DadosAgente("servidor", "linux", "1.0.0");
    private static final SecureRandom ALEATORIO = new SecureRandom();
    private static final int AGENTES = 3;

    private static Jdbi admin;
    private static Jdbi app;
    private static long tenant;
    private static long empresa;

    enum Tipo { EMITIR, ATIVAR_CERTO, ATIVAR_ERRADO, REVOGAR, AUTENTICAR }

    record Passo(Tipo tipo, int agente) { }

    private enum Estado { NAO_EMITIDO, PENDENTE, ATIVO, REVOGADO }

    private static synchronized void garantePronto() {
        if (admin == null) {
            UsuarioAppCatalogo.garantirPapeis();
            var ds = dataSourceNoSchema(SCHEMA);
            Migracoes.aplicar(ds);
            admin = Jdbi.create(ds);
            app = UsuarioAppCatalogo.jdbi(admin, SCHEMA);
            tenant = admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
            empresa = admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, "
                            + "razao_social, tipo, ambiente) values (:t, '11222333000181', '11222333', 'x', "
                            + "'EMPRESA', 'PRODUCAO')")
                    .bind("t", tenant).executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        }
    }

    @BeforeTry
    void limpa() {
        garantePronto();
        admin.useHandle(h -> h.execute("truncate agente_evento, agente_empresa, agente cascade"));
    }

    @Provide
    Arbitrary<List<Passo>> sequencias() {
        return Arbitraries.of(Tipo.class)
                .flatMap(t -> Arbitraries.integers().between(0, AGENTES - 1).map(a -> new Passo(t, a)))
                .list().ofMinSize(1).ofMaxSize(30);
    }

    private static String hashAleatorio() {
        byte[] b = new byte[32];
        ALEATORIO.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    @Property(tries = 20, shrinking = ShrinkingMode.FULL)
    void codigoAtivaNoMaximoUmaVezSoAtivoAutenticaETrilhaBateComAsTransicoes(
            @ForAll("sequencias") List<Passo> passos) {
        AtivacoesAgente ativacoes = new JdbiAtivacoesAgente(app, Clock.fixed(AGORA, ZoneOffset.UTC));
        JdbiAutenticadorIngestao autenticador = new JdbiAutenticadorIngestao(app);

        Estado[] estado = new Estado[AGENTES];
        long[] id = new long[AGENTES];
        String[] codigo = new String[AGENTES];
        CredencialAgente[] credencial = new CredencialAgente[AGENTES];
        List<List<String>> esperado = new ArrayList<>();
        for (int i = 0; i < AGENTES; i++) {
            estado[i] = Estado.NAO_EMITIDO;
            esperado.add(new ArrayList<>());
        }
        int ativacoesAceitas = 0;
        int emissoes = 0;

        for (Passo p : passos) {
            int a = p.agente();
            switch (p.tipo()) {
                case EMITIR -> {
                    if (estado[a] == Estado.NAO_EMITIDO) {
                        codigo[a] = hashAleatorio();
                        id[a] = ativacoes.emitir(new AgentePendente(tenant, "agente " + a, Set.of(empresa),
                                codigo[a], AGORA.plus(Duration.ofHours(24)), AtorAgente.OPERADOR));
                        credencial[a] = CredencialAgente.gerar(ALEATORIO);
                        estado[a] = Estado.PENDENTE;
                        esperado.get(a).add("CODIGO_EMITIDO");
                        emissoes++;
                    }
                }
                case ATIVAR_CERTO -> {
                    if (estado[a] == Estado.NAO_EMITIDO) {
                        break;
                    }
                    var r = ativacoes.ativar(codigo[a], credencial[a].hash(), DADOS, AGORA);
                    // aceita se e só se o agente ainda estava PENDENTE: uso único, e revogado não ativa
                    assertThat(r.isPresent()).isEqualTo(estado[a] == Estado.PENDENTE);
                    if (r.isPresent()) {
                        estado[a] = Estado.ATIVO;
                        esperado.get(a).add("ATIVADO");
                        ativacoesAceitas++;
                    }
                }
                case ATIVAR_ERRADO -> assertThat(ativacoes.ativar(hashAleatorio(), hashAleatorio(), DADOS, AGORA))
                        .isEmpty();
                case REVOGAR -> {
                    if (estado[a] == Estado.NAO_EMITIDO) {
                        break;
                    }
                    boolean revogou = ativacoes.revogar(tenant, id[a], AtorAgente.OPERADOR, AGORA);
                    assertThat(revogou).isEqualTo(estado[a] == Estado.PENDENTE || estado[a] == Estado.ATIVO);
                    if (revogou) {
                        estado[a] = Estado.REVOGADO;
                        esperado.get(a).add("REVOGADO");
                    }
                }
                case AUTENTICAR -> {
                    if (estado[a] == Estado.NAO_EMITIDO) {
                        break;
                    }
                    // só o ATIVO autentica; PENDENTE (token nunca gravado) e REVOGADO não
                    assertThat(autenticador.autenticar(credencial[a].token()).isPresent())
                            .isEqualTo(estado[a] == Estado.ATIVO);
                }
            }
        }

        long ativados = admin.withHandle(h -> h.createQuery("select count(*) from agente_evento where tipo = 'ATIVADO'")
                .mapTo(Long.class).one());
        assertThat(ativados).isEqualTo(ativacoesAceitas).isLessThanOrEqualTo(emissoes);
        for (int i = 0; i < AGENTES; i++) {
            if (estado[i] == Estado.NAO_EMITIDO) {
                continue;
            }
            long agenteId = id[i];
            List<String> trilha = admin.withHandle(h -> h.createQuery("select tipo from agente_evento "
                    + "where agente_id = :a order by id").bind("a", agenteId).mapTo(String.class).list());
            assertThat(trilha).isEqualTo(esperado.get(i));
            String status = admin.withHandle(h -> h.createQuery("select status from agente where id = :a")
                    .bind("a", agenteId).mapTo(String.class).one());
            assertThat(status).isEqualTo(estado[i] == Estado.PENDENTE ? "PENDENTE"
                    : estado[i] == Estado.ATIVO ? "ATIVO" : "REVOGADO");
        }
    }
}
