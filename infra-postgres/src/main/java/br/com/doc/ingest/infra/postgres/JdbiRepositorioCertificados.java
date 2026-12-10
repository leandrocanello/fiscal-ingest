package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.cofre.CertificadoGuardado;
import br.com.doc.ingest.domain.cofre.FalhaRepositorioCertificadosException;
import br.com.doc.ingest.domain.cofre.NovoCertificado;
import br.com.doc.ingest.domain.cofre.RepositorioCertificados;
import br.com.doc.ingest.domain.model.Cnpj;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.JdbiException;
import org.jdbi.v3.core.mapper.RowMapper;

import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * {@link RepositorioCertificados} em Postgres (V14/V15). Leitura e escrita por tenant passam pela
 * {@link TransacaoPorTenant} (RLS) e ainda filtram {@code tenant_id}; {@link #vencendoAte} lê todos os tenants
 * pela função {@code certificados_vencendo_ate} (security definer, DA-68). Falhas viram
 * {@link FalhaRepositorioCertificadosException} sem causa (inv. 13).
 */
public final class JdbiRepositorioCertificados implements RepositorioCertificados {

    private static final String COLUNAS = "id, tenant_id, titular_empresa_id, cnpj, fingerprint, pfx_cifrado_ref, "
            + "pfx_cifrado_sha256, senha_cifrada_ref, senha_cifrada_sha256, valido_de, valido_ate, enviado_em, enviado_por";

    private static final RowMapper<CertificadoGuardado> MAPEADOR = (rs, ctx) -> new CertificadoGuardado(
            rs.getLong("id"), rs.getLong("tenant_id"), rs.getLong("titular_empresa_id"),
            new Cnpj(rs.getString("cnpj")), rs.getString("fingerprint"),
            new BlobRef(rs.getString("pfx_cifrado_ref"), rs.getString("pfx_cifrado_sha256")),
            new BlobRef(rs.getString("senha_cifrada_ref"), rs.getString("senha_cifrada_sha256")),
            instante(rs.getObject("valido_de", OffsetDateTime.class)),
            instante(rs.getObject("valido_ate", OffsetDateTime.class)),
            instante(rs.getObject("enviado_em", OffsetDateTime.class)),
            rs.getString("enviado_por"));

    private final Jdbi jdbi;
    private final TransacaoPorTenant transacao;

    public JdbiRepositorioCertificados(Jdbi jdbi) {
        this.jdbi = jdbi;
        this.transacao = new TransacaoPorTenant(jdbi);
    }

    /**
     * {@code on conflict do nothing}: sob concorrência, quem perde espera o commit do vencedor e então lê a
     * linha dele na mesma transação (read committed vê o que já foi confirmado).
     */
    @Override
    public CertificadoGuardado registrarSeAusente(NovoCertificado novo) {
        return protegido(() -> transacao.emTransacao(novo.tenantId(), h -> h.createQuery("""
                        insert into certificado (tenant_id, titular_empresa_id, cnpj, fingerprint,
                                                 pfx_cifrado_ref, pfx_cifrado_sha256, senha_cifrada_ref, senha_cifrada_sha256,
                                                 valido_de, valido_ate, enviado_em, enviado_por)
                        values (:tenant, :titular, :cnpj, :fingerprint, :pfxRef, :pfxSha, :senhaRef, :senhaSha,
                                :validoDe, :validoAte, :enviadoEm, :enviadoPor)
                        on conflict (tenant_id, titular_empresa_id, fingerprint) do nothing
                        returning """ + " " + COLUNAS)
                .bind("tenant", novo.tenantId())
                .bind("titular", novo.titularEmpresaId())
                .bind("cnpj", novo.cnpj().valor())
                .bind("fingerprint", novo.fingerprint())
                .bind("pfxRef", novo.pfxCifrado().chave())
                .bind("pfxSha", novo.pfxCifrado().sha256())
                .bind("senhaRef", novo.senhaCifrada().chave())
                .bind("senhaSha", novo.senhaCifrada().sha256())
                .bind("validoDe", utc(novo.validoDe()))
                .bind("validoAte", utc(novo.validoAte()))
                .bind("enviadoEm", utc(novo.enviadoEm()))
                .bind("enviadoPor", novo.enviadoPor())
                .map(MAPEADOR)
                .findOne()
                .orElseGet(() -> h.createQuery("select " + COLUNAS + " from certificado "
                                + "where tenant_id = :tenant and titular_empresa_id = :titular and fingerprint = :fingerprint")
                        .bind("tenant", novo.tenantId())
                        .bind("titular", novo.titularEmpresaId())
                        .bind("fingerprint", novo.fingerprint())
                        .map(MAPEADOR)
                        .one())));
    }

    @Override
    public Optional<CertificadoGuardado> buscar(long tenantId, long certificadoId) {
        return protegido(() -> transacao.emTransacao(tenantId, h -> h.createQuery(
                        "select " + COLUNAS + " from certificado where tenant_id = :tenant and id = :id")
                .bind("tenant", tenantId)
                .bind("id", certificadoId)
                .map(MAPEADOR)
                .findOne()));
    }

    @Override
    public List<CertificadoGuardado> doTitular(long tenantId, long titularEmpresaId) {
        return protegido(() -> transacao.emTransacao(tenantId, h -> h.createQuery(
                        "select " + COLUNAS + " from certificado where tenant_id = :tenant and titular_empresa_id = :titular")
                .bind("tenant", tenantId)
                .bind("titular", titularEmpresaId)
                .map(MAPEADOR)
                .list()));
    }

    @Override
    public List<CertificadoGuardado> vencendoAte(Instant limite) {
        return protegido(() -> jdbi.withHandle(h -> h.createQuery(
                        "select " + COLUNAS + " from certificados_vencendo_ate(:limite)")
                .bind("limite", utc(limite))
                .map(MAPEADOR)
                .list()));
    }

    private static <R> R protegido(Supplier<R> acao) {
        try {
            return acao.get();
        } catch (JdbiException e) {
            // A causa fica de fora: o texto do JDBI traz os binds, e o do Postgres, a linha (inv. 13).
            throw new FalhaRepositorioCertificadosException(sqlState(e));
        }
    }

    private static OffsetDateTime utc(Instant instante) {
        return instante.atOffset(ZoneOffset.UTC);
    }

    private static Instant instante(OffsetDateTime data) {
        return data.toInstant();
    }

    private static String sqlState(Throwable falha) {
        for (Throwable t = falha; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return "desconhecido";
    }
}
