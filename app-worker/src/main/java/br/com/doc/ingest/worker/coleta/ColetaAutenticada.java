package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.adapter.Credencial;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.FilaColeta;
import br.com.doc.ingest.domain.cofre.CofreDeCertificados;
import br.com.doc.ingest.domain.cofre.ResultadoAbertura;
import br.com.doc.ingest.domain.ledger.RegistroTentativas;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/**
 * Liga o claim à coleta: certificado da coleta → cofre → adapter novo autenticado → {@link ColetorDeCnpj}.
 * A credencial é zerada logo depois de {@code autenticar}, mesmo se ela falhar (inv. 13). Sem adapter
 * ou sem credencial, o lease é solto com a pausa de falha e o adapter não é consultado.
 */
public final class ColetaAutenticada {

    private static final Logger LOG = LoggerFactory.getLogger(ColetaAutenticada.class);

    private final CertificadoDaColeta certificados;
    private final CofreDeCertificados cofre;
    private final FabricaAdapterColeta fabrica;
    private final EstadoColetaRepositorio repositorio;
    private final FilaColeta fila;
    private final CodecDocsColetados codec;
    private final RegistroTentativas tentativas;
    private final Clock clock;
    private final PoliticaColeta politica;

    public ColetaAutenticada(CertificadoDaColeta certificados, CofreDeCertificados cofre,
                             FabricaAdapterColeta fabrica, EstadoColetaRepositorio repositorio,
                             FilaColeta fila, CodecDocsColetados codec, RegistroTentativas tentativas,
                             Clock clock, PoliticaColeta politica) {
        this.certificados = Objects.requireNonNull(certificados, "certificados");
        this.cofre = Objects.requireNonNull(cofre, "cofre");
        this.fabrica = Objects.requireNonNull(fabrica, "fabrica");
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio");
        this.fila = Objects.requireNonNull(fila, "fila");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.tentativas = Objects.requireNonNull(tentativas, "tentativas");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.politica = Objects.requireNonNull(politica, "politica");
    }

    public ResultadoColeta coletar(ColetaReivindicada reivindicada) {
        ChaveColeta chave = reivindicada.posicao().chave();

        Optional<CertificadoDaColeta.Referencia> ref = certificados.buscar(chave);
        if (ref.isEmpty()) {
            return semCredencial(reivindicada, ResultadoColeta.MotivoSemCredencial.SEM_CERTIFICADO);
        }
        // adapter antes do cofre: sem adapter configurado, nada é decifrado à toa
        Optional<SourceAdapter> criado = fabrica.criar(chave.fonte(), chave.ambiente());
        if (criado.isEmpty()) {
            LOG.warn("coleta sem adapter configurado: fonte={} ambiente={}", chave.fonte().id(), chave.ambiente());
            soltar(reivindicada);
            return new ResultadoColeta.SemAdapter();
        }
        SourceAdapter adapter = criado.get();

        ResultadoAbertura abertura = cofre.abrir(ref.get().tenantId(), ref.get().certificadoId());
        switch (abertura) {
            case ResultadoAbertura.Aberto aberto -> {
                Credencial credencial = aberto.credencial();
                try {
                    adapter.autenticar(credencial);
                } finally {
                    credencial.limpar();
                }
            }
            case ResultadoAbertura.NaoEncontrado n -> {
                return semCredencial(reivindicada, ResultadoColeta.MotivoSemCredencial.NAO_ENCONTRADO);
            }
            case ResultadoAbertura.Vencido v -> {
                return semCredencial(reivindicada, ResultadoColeta.MotivoSemCredencial.VENCIDO);
            }
            case ResultadoAbertura.Indisponivel i -> {
                return semCredencial(reivindicada, ResultadoColeta.MotivoSemCredencial.INDISPONIVEL);
            }
        }
        return new ColetorDeCnpj(adapter, repositorio, fila, codec, tentativas, clock, politica).coletar(reivindicada);
    }

    private ResultadoColeta semCredencial(ColetaReivindicada reivindicada,
                                          ResultadoColeta.MotivoSemCredencial motivo) {
        // só fonte, ambiente e o motivo: nada de CNPJ em claro, ids de certificado ou segredo
        ChaveColeta chave = reivindicada.posicao().chave();
        LOG.warn("coleta sem credencial: fonte={} ambiente={} motivo={}",
                chave.fonte().id(), chave.ambiente(), motivo);
        soltar(reivindicada);
        return new ResultadoColeta.SemCredencial(motivo);
    }

    private void soltar(ColetaReivindicada reivindicada) {
        fila.liberar(reivindicada.posicao().chave(), reivindicada.dono(),
                clock.instant().plus(politica.pausaFalha()));
    }
}
