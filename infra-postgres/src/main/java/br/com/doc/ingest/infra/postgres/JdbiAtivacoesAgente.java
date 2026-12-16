package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacaoRegistrada;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.DadosAgente;
import br.com.doc.ingest.domain.push.FalhaAtivacaoException;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.JdbiException;
import org.jdbi.v3.core.statement.PreparedBatch;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * {@link AtivacoesAgente} em Postgres (V27, V28; DA-113, DA-114). Emissão e revogação correm numa transação do
 * tenant ({@link TransacaoPorTenant}). A ativação não conhece o tenant: chama {@code ativar_agente} (papel
 * {@code fiscal_ativador}) e, <b>na mesma transação</b>, fixa o tenant devolvido para ler os CNPJs; se a leitura
 * falhar, o código não é queimado. Só hashes chegam ao banco; falhas viram {@link FalhaAtivacaoException} sem
 * causa (o texto do JDBI traz os binds — inv. 13).
 */
public final class JdbiAtivacoesAgente implements AtivacoesAgente {

    private final Jdbi jdbi;
    private final TransacaoPorTenant transacao;
    private final Clock clock;

    public JdbiAtivacoesAgente(Jdbi jdbi, Clock clock) {
        this.jdbi = Objects.requireNonNull(jdbi, "jdbi");
        this.transacao = new TransacaoPorTenant(jdbi);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public long emitir(AgentePendente p) {
        OffsetDateTime agora = utc(clock.instant());
        return protegido(() -> transacao.emTransacao(p.tenantId(), h -> {
            long id = h.createUpdate("insert into agente (tenant_id, nome, status, codigo_ativacao_hash, "
                            + "codigo_expira_em, criado_em) values (:t, :nome, 'PENDENTE', :codigo, :expira, :agora)")
                    .bind("t", p.tenantId()).bind("nome", p.nome()).bind("codigo", p.codigoHash())
                    .bind("expira", utc(p.expiraEm())).bind("agora", agora)
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            PreparedBatch vinculos = h.prepareBatch(
                    "insert into agente_empresa (tenant_id, agente_id, empresa_id) values (:t, :a, :e)");
            for (long empresa : p.empresaIds()) {
                vinculos.bind("t", p.tenantId()).bind("a", id).bind("e", empresa).add();
            }
            vinculos.execute();
            evento(h, p.tenantId(), id, "CODIGO_EMITIDO", p.ator(), agora);
            return id;
        }));
    }

    @Override
    public Optional<AtivacaoRegistrada> ativar(String codigoHash, String credencialHash, DadosAgente dados,
                                               Instant agora) {
        return protegido(() -> jdbi.inTransaction(h -> {
            Optional<long[]> ativado = h.createQuery("select agente_id, tenant_id from ativar_agente("
                            + ":codigo, :credencial, :nome, :so, :versao, :agora)")
                    .bind("codigo", codigoHash).bind("credencial", credencialHash)
                    .bind("nome", dados.nome()).bind("so", dados.so()).bind("versao", dados.versao())
                    .bind("agora", utc(agora))
                    .map((rs, ctx) -> new long[] {rs.getLong("agente_id"), rs.getLong("tenant_id")})
                    .findOne();
            if (ativado.isEmpty()) {
                return Optional.empty();
            }
            long agente = ativado.get()[0];
            long tenant = ativado.get()[1];
            h.createQuery("select set_config(:variavel, :tenant, true)")
                    .bind("variavel", TransacaoPorTenant.VARIAVEL_TENANT).bind("tenant", Long.toString(tenant))
                    .mapTo(String.class).one();
            List<Cnpj> empresas = h.createQuery("select e.cnpj from agente_empresa ae "
                            + "join empresa e on e.tenant_id = ae.tenant_id and e.id = ae.empresa_id "
                            + "where ae.tenant_id = :t and ae.agente_id = :a order by e.cnpj")
                    .bind("t", tenant).bind("a", agente)
                    .map((rs, ctx) -> new Cnpj(rs.getString("cnpj").trim())).list();
            return Optional.of(new AtivacaoRegistrada(tenant, agente, empresas));
        }));
    }

    @Override
    public boolean revogar(long tenantId, long agenteId, AtorAgente ator, Instant agora) {
        OffsetDateTime quando = utc(agora);
        return protegido(() -> transacao.emTransacao(tenantId, h -> {
            int linhas = h.createUpdate("update agente set status = 'REVOGADO', revogado_em = :agora, "
                            + "codigo_ativacao_hash = null where id = :a and tenant_id = :t and status <> 'REVOGADO'")
                    .bind("agora", quando).bind("a", agenteId).bind("t", tenantId)
                    .execute();
            if (linhas == 0) {
                return false;
            }
            evento(h, tenantId, agenteId, "REVOGADO", ator, quando);
            return true;
        }));
    }

    private static void evento(Handle h, long tenant, long agente, String tipo, AtorAgente ator, OffsetDateTime em) {
        h.createUpdate("insert into agente_evento (tenant_id, agente_id, tipo, ator, ocorrido_em) "
                        + "values (:t, :a, :tipo, :ator, :em)")
                .bind("t", tenant).bind("a", agente).bind("tipo", tipo).bind("ator", ator.name()).bind("em", em)
                .execute();
    }

    private static OffsetDateTime utc(Instant instante) {
        return instante.atOffset(ZoneOffset.UTC);
    }

    private static <R> R protegido(Supplier<R> operacao) {
        try {
            return operacao.get();
        } catch (JdbiException e) {
            throw new FalhaAtivacaoException(sqlState(e));
        }
    }

    private static String sqlState(Throwable falha) {
        for (Throwable t = falha; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return "desconhecido";
    }

    @Override
    public String toString() {
        return "JdbiAtivacoesAgente";
    }
}
