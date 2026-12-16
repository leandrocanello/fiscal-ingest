package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.catalogo.ConsultaChavesSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.CanalRecebimento;
import br.com.doc.ingest.domain.push.EmpresasDoAgente;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ListarChavesPendentesUseCaseTest {

    private static final Cnpj DO_AGENTE = new Cnpj("11222333000181");
    private static final Cnpj FORA_DO_AGENTE = new Cnpj("44555666000181");
    private static final PaginaChavesSaida PAGINA = new PaginaChavesSaida(List.of(), Optional.of(99L));

    private final EmpresasFake empresas = new EmpresasFake();
    private final ConsultaFake consulta = new ConsultaFake();
    private final ListarChavesPendentesUseCase useCase = new ListarChavesPendentesUseCase(empresas, consulta);

    @Test
    void resolveAEmpresaPeloVinculoDoAgenteEDelegaAConsulta() {
        Optional<PaginaChavesSaida> pagina =
                useCase.listar(OrigemAutenticada.agente(7L, 42L), DO_AGENTE, Optional.of(10L), 50);

        assertThat(pagina).containsSame(PAGINA);
        assertThat(empresas.chamadas).containsExactly("7/42/11222333000181");
        assertThat(consulta.chamadas).containsExactly("7/300/Optional[10]/50");
    }

    @Test
    void cnpjForaDoAgenteDaVazio() {
        Optional<PaginaChavesSaida> pagina =
                useCase.listar(OrigemAutenticada.agente(7L, 42L), FORA_DO_AGENTE, Optional.empty(), 100);

        assertThat(pagina).isEmpty();
        assertThat(consulta.chamadas).isEmpty();
    }

    @Test
    void origemQueNaoEDeAgenteERecusada() {
        OrigemAutenticada upload = new OrigemAutenticada(7L, CanalRecebimento.UPLOAD, null);

        assertThatThrownBy(() -> useCase.listar(upload, DO_AGENTE, Optional.empty(), 100))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(empresas.chamadas).isEmpty();
    }

    @Test
    void limiteForaDaFaixaERecusadoAntesDeConsultar() {
        assertThatThrownBy(() -> useCase.listar(OrigemAutenticada.agente(7L, 42L), DO_AGENTE, Optional.empty(), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> useCase.listar(OrigemAutenticada.agente(7L, 42L), DO_AGENTE, Optional.empty(),
                PaginaChavesSaida.LIMITE_MAXIMO + 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(empresas.chamadas).isEmpty();
    }

    static final class EmpresasFake implements EmpresasDoAgente {
        final List<String> chamadas = new ArrayList<>();
        final Map<String, Long> vinculos = Map.of("7/42/11222333000181", 300L);

        @Override
        public Optional<Long> empresaDoAgente(long tenantId, long agenteId, Cnpj cnpj) {
            String chave = tenantId + "/" + agenteId + "/" + cnpj.valor();
            chamadas.add(chave);
            return Optional.ofNullable(vinculos.get(chave));
        }
    }

    static final class ConsultaFake implements ConsultaChavesSaidaSemXml {
        final List<String> chamadas = new ArrayList<>();

        @Override
        public PaginaChavesSaida listar(long tenantId, long empresaId, Optional<Long> apos, int limite) {
            chamadas.add(tenantId + "/" + empresaId + "/" + apos + "/" + limite);
            return PAGINA;
        }

        @Override
        public long contar(long tenantId, long empresaId) {
            throw new UnsupportedOperationException();
        }
    }
}
