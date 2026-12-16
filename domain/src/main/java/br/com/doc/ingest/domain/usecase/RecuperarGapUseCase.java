package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.adapter.BuscarUmResultado;
import br.com.doc.ingest.domain.adapter.ConsultaPontualPort;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.FaixaNsu;
import br.com.doc.ingest.domain.ledger.NsuLedger;
import br.com.doc.ingest.domain.ledger.PlanoRecuperacao;
import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;
import br.com.doc.ingest.domain.ledger.RegistroRecuperacao;
import br.com.doc.ingest.domain.ledger.RegistroTentativas;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.domain.outbox.CodificadorColetado;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Recupera buracos do ledger por consulta pontual (consNSU), dentro do orçamento (E3-S11, D1–D5).
 *
 * <p>Fluxo: buracos até o {@code ultNsu} da posição (inv. 1) → {@link PlanoRecuperacao} com o orçamento
 * persistente do {@link RegistroTentativas} → para cada NSU do plano, {@code buscarUm} e gravação atômica
 * (tentativa + ledger + {@code docs.coletados}) pelo {@link RegistroRecuperacao}. Nunca mexe no cursor.
 *
 * <ul>
 *   <li>{@code Ok} com bruto gravado → entrada com blob/schema/status + mensagem;</li>
 *   <li>{@code Ok} sem bruto → só a tentativa (inv. 5); o buraco continua aberto;</li>
 *   <li>{@code Vazio} → só a tentativa (D4); o buraco continua aberto;</li>
 *   <li>{@code IndisponivelDefinitivo} → entrada {@code FORA_PRAZO}, sem mensagem;</li>
 *   <li>{@code LimiteAtingido} → para e devolve a espera (D3);</li>
 *   <li>demais falhas → para; os NSUs restantes ficam pendentes.</li>
 * </ul>
 */
public class RecuperarGapUseCase {

    /** Faixas lidas por rodada: o orçamento por hora é bem menor que isso. */
    static final int LIMITE_FAIXAS = 1000;

    private final NsuLedger ledger;
    private final ConsultaPontualPort consulta;
    private final RegistroTentativas tentativas;
    private final RegistroRecuperacao registro;
    private final CodificadorColetado codificador;
    private final Clock clock;
    private final PoliticaRecuperacao politica;

    public RecuperarGapUseCase(NsuLedger ledger, ConsultaPontualPort consulta, RegistroTentativas tentativas,
                               RegistroRecuperacao registro, CodificadorColetado codificador, Clock clock,
                               PoliticaRecuperacao politica) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.consulta = Objects.requireNonNull(consulta, "consulta");
        this.tentativas = Objects.requireNonNull(tentativas, "tentativas");
        this.registro = Objects.requireNonNull(registro, "registro");
        this.codificador = Objects.requireNonNull(codificador, "codificador");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.politica = Objects.requireNonNull(politica, "politica");
    }

    public ResultadoRecuperacao executar(PosicaoColeta posicao, String workerId) {
        Objects.requireNonNull(posicao, "posicao");
        Objects.requireNonNull(workerId, "workerId");
        if (!politica.ligada()) {
            return ResultadoRecuperacao.vazio();
        }
        ChaveColeta chave = posicao.chave();
        Instant agora = clock.instant();
        Instant umaHoraAtras = agora.minus(Duration.ofHours(1));

        List<FaixaNsu> faixas = ledger.buracos(chave, posicao.ultNsu(), LIMITE_FAIXAS);
        if (faixas.isEmpty()) {
            return ResultadoRecuperacao.vazio();
        }
        PlanoRecuperacao.Resultado plano = PlanoRecuperacao.calcular(faixas, posicao.ultNsu(),
                tentativas.vaziosPorNsu(chave),
                tentativas.pontuaisDesde(chave, umaHoraAtras),
                tentativas.pontuaisGlobaisDesde(chave.ambiente(), umaHoraAtras),
                agora, politica);

        List<Nsu> recuperados = new ArrayList<>();
        List<Nsu> pendentes = new ArrayList<>();
        List<Nsu> foraDoPrazo = new ArrayList<>();
        Optional<Duration> limite = Optional.empty();
        boolean parou = false;

        for (Nsu nsu : plano.aConsultar()) {
            if (parou) {
                pendentes.add(nsu);
                continue;
            }
            Instant inicio = clock.instant();
            BuscarUmResultado r = consulta.buscarUm(chave.fonte(), chave.cnpj(), nsu);
            Instant fim = clock.instant();
            Tentativa tentativa = new Tentativa(chave, TipoConsulta.CONS_NSU, inicio,
                    Optional.empty(), Optional.empty(), Optional.of(nsu), Tentativa.nomeDe(r.desfecho()),
                    r.documento().isPresent() ? 1 : 0,
                    Math.max(0, Duration.between(inicio, fim).toMillis()), workerId);

            switch (r.desfecho()) {
                case Desfecho.Ok ok -> {
                    Optional<Documento> doc = r.documento()
                            .filter(d -> d.blobRef().isPresent() && nsu.equals(d.nsu()));
                    if (doc.isPresent()) {
                        Documento d = doc.get();
                        EntradaLedger entrada = new EntradaLedger(nsu, d.statusNsu(), d.blobRef(),
                                Optional.of(d.schema()));
                        MensagemOutbox mensagem = codificador.codificar(chave, d);
                        registro.registrar(tentativa, Optional.of(entrada), Optional.of(mensagem));
                        recuperados.add(nsu);
                    } else {
                        // inv. 5: sem bruto gravado não há ledger; o buraco continua aberto
                        registro.registrar(tentativa, Optional.empty(), Optional.empty());
                        pendentes.add(nsu);
                    }
                }
                case Desfecho.Vazio v -> {
                    registro.registrar(tentativa, Optional.empty(), Optional.empty());
                    pendentes.add(nsu);
                }
                case Desfecho.IndisponivelDefinitivo d -> {
                    registro.registrar(tentativa,
                            Optional.of(new EntradaLedger(nsu, StatusNsu.FORA_PRAZO)), Optional.empty());
                    foraDoPrazo.add(nsu);
                }
                case Desfecho.LimiteAtingido l -> {
                    registro.registrar(tentativa, Optional.empty(), Optional.empty());
                    pendentes.add(nsu);
                    limite = Optional.of(l.retryApos());
                    parou = true;
                }
                case Desfecho.IndisponivelTemporario t -> parou = pararCom(tentativa, nsu, pendentes);
                case Desfecho.ServicoFora s -> parou = pararCom(tentativa, nsu, pendentes);
                case Desfecho.ErroAutenticacao e -> parou = pararCom(tentativa, nsu, pendentes);
            }
        }
        return new ResultadoRecuperacao(recuperados, pendentes, foraDoPrazo, plano.esgotados(), limite);
    }

    private boolean pararCom(Tentativa tentativa, Nsu nsu, List<Nsu> pendentes) {
        registro.registrar(tentativa, Optional.empty(), Optional.empty());
        pendentes.add(nsu);
        return true;
    }
}
