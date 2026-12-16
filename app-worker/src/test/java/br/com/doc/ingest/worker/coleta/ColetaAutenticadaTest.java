package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.adapter.AdapterDescriptor;
import br.com.doc.ingest.domain.adapter.BuscarLoteResultado;
import br.com.doc.ingest.domain.adapter.BuscarUmResultado;
import br.com.doc.ingest.domain.adapter.ContextoConsulta;
import br.com.doc.ingest.domain.adapter.Credencial;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.ConfirmacaoLote;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.FilaColeta;
import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.coleta.ResultadoCas;
import br.com.doc.ingest.domain.coleta.ResultadoTroca;
import br.com.doc.ingest.domain.coleta.VinculoCertificado;
import br.com.doc.ingest.domain.cofre.CofreDeCertificados;
import br.com.doc.ingest.domain.cofre.FalhaAbertura;
import br.com.doc.ingest.domain.cofre.PedidoGuarda;
import br.com.doc.ingest.domain.cofre.ResultadoAbertura;
import br.com.doc.ingest.domain.cofre.ResultadoGuarda;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Passo 4 da E4-S07: claim → certificado → cofre → adapter novo autenticado → coletor (DA-90, DA-91). */
class ColetaAutenticadaTest {

    private static final Instant AGORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final FonteId FONTE = new FonteId("nfe-nacional");
    private static final ChaveColeta CHAVE =
            new ChaveColeta(FONTE, new Cnpj("11222333000181"), Ambiente.HOMOLOGACAO);
    private static final PoliticaColeta POLITICA = new PoliticaColeta(
            Duration.ofMinutes(5), Duration.ofHours(1), Duration.ofMinutes(2), 2, Duration.ofMinutes(10));
    private static final byte[] PFX = {1, 2, 3, 4};
    private static final char[] SENHA = "segredo".toCharArray();

    private final Clock clock = Clock.fixed(AGORA, ZoneOffset.UTC);
    private final FilaEmMemoria fila = new FilaEmMemoria();
    private final RepositorioEmMemoria repo = new RepositorioEmMemoria();
    private final CertificadosEmMemoria certificados = new CertificadosEmMemoria();
    private final CofreEmMemoria cofre = new CofreEmMemoria();
    private final FabricaEmMemoria fabrica = new FabricaEmMemoria();

    private ColetaAutenticada coleta() {
        return new ColetaAutenticada(certificados, cofre, fabrica, repo, fila,
                new CodecDocsColetados(), new RegistroTentativasEmMemoria(), clock, POLITICA);
    }

    private static ColetaReivindicada reivindicada() {
        return new ColetaReivindicada(
                new PosicaoColeta(CHAVE, Cursor.inicial(), new Nsu(0), 0), "worker-1", AGORA.plusSeconds(120));
    }

    @Test
    void abreOCertificadoDaColetaAutenticaUmAdapterNovoZeraACredencialEColeta() {
        certificados.referencia = Optional.of(new CertificadoDaColeta.Referencia(7, 42));
        cofre.resultado = () -> new ResultadoAbertura.Aberto(new Credencial(PFX, SENHA));

        ResultadoColeta r = coleta().coletar(reivindicada());

        assertThat(r).isInstanceOf(ResultadoColeta.Vazia.class);
        assertThat(certificados.pedidos).containsExactly(CHAVE);
        assertThat(cofre.pedidos).containsExactly(List.of(7L, 42L));
        assertThat(fabrica.pedidos).containsExactly(List.of(FONTE, Ambiente.HOMOLOGACAO));
        AdapterVazio adapter = fabrica.criados.getFirst();
        assertThat(adapter.autenticada).isNotNull();
        assertThat(adapter.chamadasBuscarLote).isEqualTo(1);
        // inv. 13: a credencial é zerada logo depois de autenticar
        assertThat(adapter.autenticada.pfx()).containsOnly((byte) 0);
        assertThat(adapter.autenticada.senha()).containsOnly('\0');
        assertThat(adapter.autenticadaAntesDeBuscar).isTrue();
    }

    @Test
    void duasColetasRecebemInstanciasDistintasDeAdapter() {
        certificados.referencia = Optional.of(new CertificadoDaColeta.Referencia(7, 42));
        cofre.resultado = () -> new ResultadoAbertura.Aberto(new Credencial(PFX, SENHA));
        ColetaAutenticada coleta = coleta();

        coleta.coletar(reivindicada());
        coleta.coletar(reivindicada());

        assertThat(fabrica.criados).hasSize(2);
        assertThat(fabrica.criados.get(0)).isNotSameAs(fabrica.criados.get(1));
    }

    @Test
    void semCertificadoVinculadoLiberaComPausaSemChamarAdapter() {
        certificados.referencia = Optional.empty();

        ResultadoColeta r = coleta().coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.SemCredencial(ResultadoColeta.MotivoSemCredencial.SEM_CERTIFICADO));
        assertLiberadoSemConsulta();
        assertThat(cofre.pedidos).isEmpty();
    }

    @Test
    void certificadoNaoEncontradoNoCofreLiberaComPausa() {
        certificados.referencia = Optional.of(new CertificadoDaColeta.Referencia(7, 42));
        cofre.resultado = ResultadoAbertura.NaoEncontrado::new;

        ResultadoColeta r = coleta().coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.SemCredencial(ResultadoColeta.MotivoSemCredencial.NAO_ENCONTRADO));
        assertLiberadoSemConsulta();
    }

    @Test
    void certificadoVencidoLiberaComPausa() {
        certificados.referencia = Optional.of(new CertificadoDaColeta.Referencia(7, 42));
        cofre.resultado = () -> new ResultadoAbertura.Vencido(AGORA.minusSeconds(1));

        ResultadoColeta r = coleta().coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.SemCredencial(ResultadoColeta.MotivoSemCredencial.VENCIDO));
        assertLiberadoSemConsulta();
    }

    @Test
    void certificadoIndisponivelLiberaComPausa() {
        certificados.referencia = Optional.of(new CertificadoDaColeta.Referencia(7, 42));
        cofre.resultado = () -> new ResultadoAbertura.Indisponivel(FalhaAbertura.KEK_DESCONHECIDA);

        ResultadoColeta r = coleta().coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.SemCredencial(ResultadoColeta.MotivoSemCredencial.INDISPONIVEL));
        assertLiberadoSemConsulta();
    }

    @Test
    void fonteOuAmbienteSemAdapterConfiguradoLiberaComPausaENaoAbreOCofre() {
        certificados.referencia = Optional.of(new CertificadoDaColeta.Referencia(7, 42));
        cofre.resultado = () -> new ResultadoAbertura.Aberto(new Credencial(PFX, SENHA));
        fabrica.configurado = false;

        ResultadoColeta r = coleta().coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.SemAdapter());
        assertLiberadoSemConsulta();
        // sem adapter, nada é decifrado à toa
        assertThat(cofre.pedidos).isEmpty();
    }

    @Test
    void credencialEZeradaMesmoSeAutenticarFalhar() {
        certificados.referencia = Optional.of(new CertificadoDaColeta.Referencia(7, 42));
        List<Credencial> entregues = new ArrayList<>();
        cofre.resultado = () -> {
            Credencial c = new Credencial(PFX, SENHA);
            entregues.add(c);
            return new ResultadoAbertura.Aberto(c);
        };
        fabrica.falharAoAutenticar = true;

        try {
            coleta().coletar(reivindicada());
        } catch (IllegalStateException esperado) {
            // a falha sobe para o laço, que a loga
        }

        assertThat(entregues).hasSize(1);
        assertThat(entregues.getFirst().pfx()).containsOnly((byte) 0);
        assertThat(entregues.getFirst().senha()).containsOnly('\0');
    }

    private void assertLiberadoSemConsulta() {
        assertThat(fabrica.criados).allSatisfy(a -> assertThat(a.chamadasBuscarLote).isZero());
        assertThat(fila.liberacoes).containsExactly(AGORA.plus(POLITICA.pausaFalha()));
        assertThat(repo.confirmacoes).isZero();
    }

    // ---------- dublês ----------

    private static final class CertificadosEmMemoria implements CertificadoDaColeta {
        Optional<Referencia> referencia = Optional.empty();
        final List<ChaveColeta> pedidos = new ArrayList<>();

        @Override
        public Optional<Referencia> buscar(ChaveColeta chave) {
            pedidos.add(chave);
            return referencia;
        }
    }

    private static final class CofreEmMemoria implements CofreDeCertificados {
        java.util.function.Supplier<ResultadoAbertura> resultado = ResultadoAbertura.NaoEncontrado::new;
        final List<List<Long>> pedidos = new ArrayList<>();

        @Override
        public ResultadoGuarda guardar(PedidoGuarda pedido) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ResultadoAbertura abrir(long tenantId, long certificadoId) {
            pedidos.add(List.of(tenantId, certificadoId));
            return resultado.get();
        }
    }

    private static final class FabricaEmMemoria implements FabricaAdapterColeta {
        boolean configurado = true;
        boolean falharAoAutenticar;
        final List<List<Object>> pedidos = new ArrayList<>();
        final List<AdapterVazio> criados = new ArrayList<>();

        @Override
        public Optional<SourceAdapter> criar(FonteId fonte, Ambiente ambiente) {
            pedidos.add(List.of(fonte, ambiente));
            if (!configurado) {
                return Optional.empty();
            }
            AdapterVazio a = new AdapterVazio(falharAoAutenticar);
            criados.add(a);
            return Optional.of(a);
        }
    }

    /** Guarda a própria instância de credencial recebida, para conferir que foi zerada. */
    private static final class AdapterVazio implements SourceAdapter {
        private final boolean falhar;
        Credencial autenticada;
        boolean autenticadaAntesDeBuscar;
        int chamadasBuscarLote;

        AdapterVazio(boolean falhar) {
            this.falhar = falhar;
        }

        @Override
        public AdapterDescriptor descritor() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void autenticar(Credencial credencial) {
            if (falhar) {
                throw new IllegalStateException("pfx inválido");
            }
            this.autenticada = credencial;
        }

        @Override
        public BuscarLoteResultado buscarLote(ContextoConsulta ctx, Cursor cursor) {
            chamadasBuscarLote++;
            autenticadaAntesDeBuscar = autenticada != null;
            return new BuscarLoteResultado(List.of(), cursor, new Nsu(0), false, new Desfecho.Vazio());
        }

        @Override
        public BuscarUmResultado buscarUm(FonteId fonte, Cnpj cnpj, Nsu nsu) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FilaEmMemoria implements FilaColeta {
        final List<Instant> liberacoes = new ArrayList<>();

        @Override
        public List<ColetaReivindicada> reivindicar(PedidoReivindicacao pedido) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean renovar(ChaveColeta chave, String dono, Duration lease) {
            return true;
        }

        @Override
        public boolean liberar(ChaveColeta chave, String dono, Instant proximoDue) {
            liberacoes.add(proximoDue);
            return true;
        }

        @Override
        public void registrarBloqueio(ChaveColeta chave, Instant bloqueadoAte) {
        }
    }

    private static final class RepositorioEmMemoria implements EstadoColetaRepositorio {
        int confirmacoes;

        @Override
        public ResultadoCas confirmarLote(ConfirmacaoLote confirmacao) {
            confirmacoes++;
            return new ResultadoCas.Aplicado(1);
        }

        @Override
        public void criarSeAusente(ChaveColeta chave) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<PosicaoColeta> carregar(ChaveColeta chave) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ResultadoTroca trocarCertificado(ChaveColeta chave, Long esperado, long novo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<VinculoCertificado> certificadosDoCnpj(Cnpj cnpj) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<br.com.doc.ingest.domain.coleta.EstadoColeta> estadoAtual(ChaveColeta chave) {
            throw new UnsupportedOperationException();
        }
    }
}
