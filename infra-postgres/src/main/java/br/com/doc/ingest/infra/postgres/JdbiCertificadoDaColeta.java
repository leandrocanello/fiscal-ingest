package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import org.jdbi.v3.core.Jdbi;

import java.util.Optional;

/**
 * Qual certificado abre a coleta de um {@code (fonte, cnpj_consultado, ambiente)}: chama a função
 * {@code certificado_da_coleta} da V24 (DA-90), sem tenant fixado na sessão. Devolve só ids; quem abre o
 * {@code .pfx} é o cofre, que confere o tenant de novo.
 */
public final class JdbiCertificadoDaColeta {

    /** Ids para {@code CofreDeCertificados.abrir(tenantId, certificadoId)}. */
    public record Referencia(long tenantId, long certificadoId) {
    }

    private final Jdbi jdbi;

    public JdbiCertificadoDaColeta(Jdbi jdbi) {
        this.jdbi = jdbi;
    }

    public Optional<Referencia> buscar(ChaveColeta chave) {
        return jdbi.withHandle(h -> h.createQuery(
                        "select tenant_id, certificado_id from certificado_da_coleta(:fonte, :cnpj, :ambiente)")
                .bind("fonte", chave.fonte().id())
                .bind("cnpj", chave.cnpj().valor())
                .bind("ambiente", chave.ambiente().name())
                .map((rs, ctx) -> new Referencia(rs.getLong("tenant_id"), rs.getLong("certificado_id")))
                .findOne());
    }
}
