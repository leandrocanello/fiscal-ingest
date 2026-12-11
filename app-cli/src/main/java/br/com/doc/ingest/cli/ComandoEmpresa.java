package br.com.doc.ingest.cli;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.infra.postgres.TransacaoPorTenant;
import org.jdbi.v3.core.Jdbi;

import javax.sql.DataSource;
import java.io.PrintStream;
import java.util.Optional;
import java.util.Set;

/**
 * {@code empresa}: cadastra a empresa do tenant (idempotente por {@code (tenant, cnpj)}, DA-98) e imprime o id.
 * A RLS é FORCE, então tudo roda com {@code app.tenant_id}. O CNPJ nunca vai para a saída de erro (inv. 13).
 */
final class ComandoEmpresa implements Comando {

    private static final Set<String> TIPOS = Set.of("EMPRESA", "ESCRITORIO");
    private static final Set<String> AMBIENTES = Set.of("HOMOLOGACAO", "PRODUCAO");

    private final Jdbi jdbi;
    private final PrintStream saida;
    private final PrintStream erro;

    ComandoEmpresa(DataSource dono, PrintStream saida, PrintStream erro) {
        this.jdbi = Jdbi.create(dono);
        this.saida = saida;
        this.erro = erro;
    }

    @Override
    public int executar(Argumentos a) {
        String cnpj = a.valor("cnpj").orElseThrow();
        String tipo = a.valor("tipo").orElseThrow();
        String ambiente = a.valor("ambiente").orElseThrow();
        long tenant;
        try {
            tenant = Long.parseLong(a.valor("tenant").orElseThrow());
        } catch (NumberFormatException e) {
            erro.println("--tenant deve ser numérico");
            return 2;
        }
        if (tenant <= 0 || !Cnpj.valido(cnpj) || !TIPOS.contains(tipo) || !AMBIENTES.contains(ambiente)) {
            erro.println("Opções inválidas: confira --tenant, --cnpj (DV), --tipo (EMPRESA|ESCRITORIO) e "
                    + "--ambiente (HOMOLOGACAO|PRODUCAO)");
            return 2;
        }
        String razao = a.valor("razao-social").orElseThrow();
        try {
            boolean tenantExiste = new TransacaoPorTenant(jdbi).emTransacao(tenant, h ->
                    h.createQuery("select count(*) from tenant where id = :t").bind("t", tenant)
                            .mapTo(Long.class).one() > 0);
            if (!tenantExiste) {
                erro.println("Tenant inexistente: " + tenant);
                return 1;
            }
            long id = new TransacaoPorTenant(jdbi).emTransacao(tenant, h -> {
                Optional<Long> existente = h.createQuery("select id from empresa where tenant_id = :t and cnpj = :c")
                        .bind("t", tenant).bind("c", cnpj).mapTo(Long.class).findOne();
                if (existente.isPresent()) {
                    return existente.get();
                }
                return h.createQuery("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, "
                                + "ambiente) values (:t, :c, :r, :rs, :tp, :am) returning id")
                        .bind("t", tenant).bind("c", cnpj).bind("r", cnpj.substring(0, 8)).bind("rs", razao)
                        .bind("tp", tipo).bind("am", ambiente).mapTo(Long.class).one();
            });
            saida.println(id);
            return 0;
        } catch (RuntimeException e) {
            erro.println("Falha ao cadastrar a empresa (" + e.getClass().getSimpleName() + ")");
            return 1;
        }
    }
}
