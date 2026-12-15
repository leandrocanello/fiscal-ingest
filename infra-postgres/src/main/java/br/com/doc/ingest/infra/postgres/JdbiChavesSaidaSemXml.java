package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.catalogo.ChaveSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.ConsultaChavesSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.FalhaCatalogoException;
import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import org.jdbi.v3.core.HandleCallback;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.JdbiException;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/**
 * {@link ConsultaChavesSaidaSemXml} em Postgres (DA-104). Uma chave de SAÍDA da empresa sai da lista só
 * quando há {@code COMPLETO} com alguma proveniência de confiança diferente de {@code DECLARADO}; a
 * paginação é keyset por {@code documento.id} (§11.2). Roda com o tenant fixado, para a RLS valer.
 */
public final class JdbiChavesSaidaSemXml implements ConsultaChavesSaidaSemXml {

    // Parâmetros :tenant e :empresa. "Sem XML confiável" não depende da situação (DA-103).
    // Pacote-privado só para o ChavesSaidaSemXmlRlsTest rodar o SQL cru contra a RLS.
    static final String PENDENTES = """
            from documento d
            join documento_empresa de
              on de.documento_id = d.id and de.tenant_id = d.tenant_id
            where de.tenant_id = :tenant and de.empresa_id = :empresa and de.direcao = 'SAIDA'
              and not exists (
                select 1
                from arquivo a
                join proveniencia p on p.arquivo_id = a.id and p.tenant_id = a.tenant_id
                where a.documento_id = d.id and a.tenant_id = d.tenant_id
                  and a.tipo = 'COMPLETO' and p.confianca <> 'DECLARADO')
            """;

    private final TransacaoPorTenant transacao;

    public JdbiChavesSaidaSemXml(Jdbi jdbi) {
        this.transacao = new TransacaoPorTenant(jdbi);
    }

    @Override
    public PaginaChavesSaida listar(long tenantId, long empresaId, Optional<Long> aposDocumentoId, int limite) {
        PaginaChavesSaida.validarLimite(limite);
        List<ChaveSaidaSemXml> lidos = noTenant(tenantId, h -> h.createQuery("""
                        select d.id, d.chave_acesso, d.situacao,
                               (select min(a.recebido_em) from arquivo a
                                 where a.documento_id = d.id and a.tenant_id = d.tenant_id) as conhecida_desde,
                               exists (select 1 from arquivo a
                                        where a.documento_id = d.id and a.tenant_id = d.tenant_id
                                          and a.tipo = 'COMPLETO') as xml_so_declarado
                        """ + PENDENTES + """
                          and d.id > :apos
                        order by d.id
                        limit :limite
                        """)
                .bind("tenant", tenantId)
                .bind("empresa", empresaId)
                .bind("apos", aposDocumentoId.orElse(0L))
                .bind("limite", limite + 1)
                .map((rs, ctx) -> ChaveSaidaSemXml.daChave(
                        rs.getLong("id"),
                        new ChaveAcesso(rs.getString("chave_acesso")),
                        SituacaoDocumento.valueOf(rs.getString("situacao")),
                        rs.getObject("conhecida_desde", Timestamp.class).toInstant(),
                        rs.getBoolean("xml_so_declarado")))
                .list());
        if (lidos.size() <= limite) {
            return new PaginaChavesSaida(lidos, Optional.empty());
        }
        List<ChaveSaidaSemXml> itens = lidos.subList(0, limite);
        return new PaginaChavesSaida(itens, Optional.of(itens.getLast().documentoId()));
    }

    @Override
    public long contar(long tenantId, long empresaId) {
        return noTenant(tenantId, h -> h.createQuery("select count(*) " + PENDENTES)
                .bind("tenant", tenantId)
                .bind("empresa", empresaId)
                .mapTo(Long.class)
                .one());
    }

    private <R> R noTenant(long tenantId, HandleCallback<R, RuntimeException> acao) {
        try {
            return transacao.emTransacao(tenantId, acao);
        } catch (JdbiException e) {
            // A causa fica de fora: o texto do JDBI traz os binds (inv. 13).
            throw new FalhaCatalogoException(sqlState(e));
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
}
