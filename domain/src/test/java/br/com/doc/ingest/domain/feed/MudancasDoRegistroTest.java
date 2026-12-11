package br.com.doc.ingest.domain.feed;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.doc.ingest.domain.catalogo.Direcao;
import br.com.doc.ingest.domain.catalogo.ResultadoRegistro;
import br.com.doc.ingest.domain.catalogo.VinculoEmpresa;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MudancasDoRegistroTest {

    private static final long TENANT = 7L;
    private static final long DOC = 30L;
    private static final long ARQ = 40L;
    private static final Instant AGORA = Instant.parse("2026-12-11T10:00:00Z");

    private static ResultadoRegistro resultado(
            boolean criado, boolean alterado, boolean arquivoNovo, boolean provNova, List<VinculoEmpresa> novos) {
        return new ResultadoRegistro(DOC, ARQ, criado, alterado, arquivoNovo, provNova, novos);
    }

    private static MudancaCatalogo m(long empresa, TipoMudanca tipo) {
        return new MudancaCatalogo(TENANT, empresa, DOC, ARQ, tipo, AGORA);
    }

    @Test
    void documentoCriadoGeraRecebidoParaCadaVinculoNovo() {
        var r = resultado(true, false, true, true, List.of(
                new VinculoEmpresa(11L, Direcao.SAIDA), new VinculoEmpresa(12L, Direcao.ENTRADA)));

        assertThat(MudancasDoRegistro.calcular(TENANT, r, Set.of(), AGORA))
                .containsExactly(m(11L, TipoMudanca.RECEBIDO), m(12L, TipoMudanca.RECEBIDO));
    }

    @Test
    void vinculoNovoEmDocumentoExistenteGeraRecebidoSoParaEle() {
        var r = resultado(false, false, false, true, List.of(new VinculoEmpresa(12L, Direcao.ENTRADA)));

        assertThat(MudancasDoRegistro.calcular(TENANT, r, Set.of(11L), AGORA))
                .containsExactly(m(12L, TipoMudanca.RECEBIDO));
    }

    @Test
    void arquivoNovoOuDocumentoAlteradoGeraAtualizadoParaEmpresasJaVinculadas() {
        var arquivoNovo = resultado(false, false, true, true, List.of(new VinculoEmpresa(13L, Direcao.ENTRADA)));
        var alterado = resultado(false, true, false, true, List.of());

        assertThat(MudancasDoRegistro.calcular(TENANT, arquivoNovo, Set.of(12L, 11L), AGORA))
                .containsExactly(
                        m(11L, TipoMudanca.ATUALIZADO),
                        m(12L, TipoMudanca.ATUALIZADO),
                        m(13L, TipoMudanca.RECEBIDO));
        assertThat(MudancasDoRegistro.calcular(TENANT, alterado, Set.of(11L), AGORA))
                .containsExactly(m(11L, TipoMudanca.ATUALIZADO));
    }

    @Test
    void soProvenienciaNovaNaoGeraMudanca() {
        var r = resultado(false, false, false, true, List.of());

        assertThat(MudancasDoRegistro.calcular(TENANT, r, Set.of(11L, 12L), AGORA)).isEmpty();
    }

    @Test
    void semVinculoNaoGeraMudanca() {
        var r = resultado(true, false, true, true, List.of());

        assertThat(MudancasDoRegistro.calcular(TENANT, r, Set.of(), AGORA)).isEmpty();
    }

    @Test
    void empresaComEntradaESaidaGeraUmaMudancaSo() {
        var r = resultado(true, false, true, true, List.of(
                new VinculoEmpresa(11L, Direcao.SAIDA), new VinculoEmpresa(11L, Direcao.ENTRADA)));

        assertThat(MudancasDoRegistro.calcular(TENANT, r, Set.of(), AGORA))
                .containsExactly(m(11L, TipoMudanca.RECEBIDO));
    }
}
