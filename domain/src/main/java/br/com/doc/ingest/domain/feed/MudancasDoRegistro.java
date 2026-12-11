package br.com.doc.ingest.domain.feed;

import br.com.doc.ingest.domain.catalogo.ResultadoRegistro;
import br.com.doc.ingest.domain.catalogo.VinculoEmpresa;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Regra (DA-76) que transforma o resultado de um registro no catálogo nas mudanças do feed, uma por empresa:
 * <ul>
 *   <li>{@code RECEBIDO} para cada empresa com vínculo novo que ainda não estava vinculada;</li>
 *   <li>{@code ATUALIZADO} para as empresas já vinculadas quando há arquivo novo ou o documento mudou;</li>
 *   <li>só proveniência nova, ou nenhum vínculo (quarentena {@code SEM_EMPRESA}), não gera nada.</li>
 * </ul>
 */
public final class MudancasDoRegistro {

    private MudancasDoRegistro() {
    }

    /**
     * @param tenantId             tenant do registro
     * @param r                    o que o registro mudou
     * @param empresasJaVinculadas empresas vinculadas ao documento antes deste registro
     * @param agora                instante da mudança
     * @return mudanças em ordem de empresa
     */
    public static List<MudancaCatalogo> calcular(
            long tenantId, ResultadoRegistro r, Set<Long> empresasJaVinculadas, Instant agora) {
        Objects.requireNonNull(r, "r");
        Objects.requireNonNull(empresasJaVinculadas, "empresasJaVinculadas");
        Objects.requireNonNull(agora, "agora");

        var recebidas = new TreeSet<Long>();
        for (VinculoEmpresa v : r.vinculosNovos()) {
            if (!empresasJaVinculadas.contains(v.empresaId())) {
                recebidas.add(v.empresaId());
            }
        }
        var atualizadas = new TreeSet<Long>();
        if (r.arquivoNovo() || r.documentoAlterado()) {
            atualizadas.addAll(empresasJaVinculadas);
            atualizadas.removeAll(recebidas);
        }

        var todas = new TreeSet<Long>(recebidas);
        todas.addAll(atualizadas);
        var mudancas = new ArrayList<MudancaCatalogo>(todas.size());
        for (long empresa : todas) {
            var tipo = recebidas.contains(empresa) ? TipoMudanca.RECEBIDO : TipoMudanca.ATUALIZADO;
            mudancas.add(new MudancaCatalogo(tenantId, empresa, r.documentoId(), r.arquivoId(), tipo, agora));
        }
        return List.copyOf(mudancas);
    }
}
