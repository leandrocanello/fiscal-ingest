package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.adapter.BuscarLoteResultado;
import br.com.doc.ingest.domain.adapter.ContextoConsulta;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.ConfirmacaoLote;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.FilaColeta;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.coleta.ResultadoCas;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.RegistroTentativas;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.usecase.RecuperarGapUseCase;
import br.com.doc.ingest.domain.usecase.ResultadoRecuperacao;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Coleta um CNPJ já reivindicado (§6.7). Decide só por {@link Desfecho}; o XML nunca passa por
 * aqui, só metadado e {@code BlobRef} (inv. 3 e 4). Ledger, cursor e outbox vão na mesma
 * confirmação (inv. 5, ADR-015). Cada {@code buscarLote} vira uma {@link Tentativa} no {@code ledger_tentativa},
 * qualquer que seja o desfecho.
 *
 * <p>Com a recuperação ligada ({@link PoliticaColeta#recuperacao()}), uma rodada de {@link RecuperarGapUseCase}
 * roda depois da primeira renovação do lease e antes do primeiro {@code buscarLote} (inv. 2: dentro do lease).
 * Ela nunca mexe no cursor (inv. 1). Se a fonte acusar limite, o CNPJ é bloqueado e o lote não é buscado (D3);
 * nas demais falhas, segue para a distribuição.
 */
public final class ColetorDeCnpj {

    private final SourceAdapter adapter;
    private final EstadoColetaRepositorio repositorio;
    private final FilaColeta fila;
    private final CodecDocsColetados codec;
    private final RegistroTentativas tentativas;
    private final Clock clock;
    private final PoliticaColeta politica;
    private final Optional<RecuperarGapUseCase> recuperar;

    /** Sem recuperação de buracos. */
    public ColetorDeCnpj(SourceAdapter adapter, EstadoColetaRepositorio repositorio, FilaColeta fila,
                         CodecDocsColetados codec, RegistroTentativas tentativas, Clock clock,
                         PoliticaColeta politica) {
        this(adapter, repositorio, fila, codec, tentativas, clock, politica, null);
    }

    /** Com recuperação de buracos; ela só roda se {@code politica.recuperacao().ligada()}. */
    public ColetorDeCnpj(SourceAdapter adapter, EstadoColetaRepositorio repositorio, FilaColeta fila,
                         CodecDocsColetados codec, RegistroTentativas tentativas, Clock clock,
                         PoliticaColeta politica, RecuperarGapUseCase recuperar) {
        this.recuperar = Optional.ofNullable(recuperar);
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio");
        this.fila = Objects.requireNonNull(fila, "fila");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.tentativas = Objects.requireNonNull(tentativas, "tentativas");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.politica = Objects.requireNonNull(politica, "politica");
    }

    public ResultadoColeta coletar(ColetaReivindicada reivindicada) {
        PosicaoColeta posicao = reivindicada.posicao();
        String dono = reivindicada.dono();
        var chave = posicao.chave();
        var contexto = new ContextoConsulta(chave.fonte(), chave.cnpj());
        int paginas = 0;
        int documentos = 0;
        boolean recuperou = false;

        while (true) {
            if (!fila.renovar(chave, dono, politica.lease())) {
                return new ResultadoColeta.PerdeuLease();
            }
            if (!recuperou) {
                recuperou = true;
                Optional<Duration> limite = recuperarBuracos(posicao, dono);
                if (limite.isPresent()) {
                    // D3: a fonte acusou limite na consulta pontual; não arrisca a distribuição
                    Instant fim = clock.instant().plus(limite.get());
                    fila.registrarBloqueio(chave, fim);
                    fila.liberar(chave, dono, fim);
                    return new ResultadoColeta.LimiteAtingido(fim);
                }
            }
            Cursor cursor = posicao.cursor();
            Instant inicio = clock.instant();
            BuscarLoteResultado lote = adapter.buscarLote(contexto, cursor);

            Instant agora = clock.instant();
            // antes do switch: o que vier depois (falha de gravação, CAS, exceção) não apaga a trilha
            tentativas.registrar(tentativaDe(chave, cursor, lote, inicio, agora, dono));
            switch (lote.desfecho()) {
                case Desfecho.Ok ok -> { }
                case Desfecho.Vazio v -> {
                    if (lote.ultNsu().ehMaiorQue(posicao.ultNsu())) {
                        repositorio.confirmarLote(new ConfirmacaoLote(
                                posicao, lote.proximoCursor(), lote.ultNsu(), List.of()));
                    }
                    Instant fim = agora.plus(politica.janelaVazio());
                    fila.registrarBloqueio(chave, fim);
                    fila.liberar(chave, dono, fim);
                    return new ResultadoColeta.Vazia(fim);
                }
                case Desfecho.LimiteAtingido l -> {
                    Instant fim = agora.plus(l.retryApos());
                    fila.registrarBloqueio(chave, fim);
                    fila.liberar(chave, dono, fim);
                    return new ResultadoColeta.LimiteAtingido(fim);
                }
                case Desfecho.IndisponivelTemporario t -> {
                    Instant quando = agora.plus(t.retryApos());
                    fila.liberar(chave, dono, quando);
                    return new ResultadoColeta.IndisponivelTemporario(quando);
                }
                case Desfecho.ServicoFora s -> {
                    Instant quando = agora.plus(politica.pausaFalha());
                    fila.liberar(chave, dono, quando);
                    return new ResultadoColeta.ServicoFora(quando);
                }
                case Desfecho.ErroAutenticacao e -> {
                    fila.liberar(chave, dono, agora.plus(politica.pausaFalha()));
                    return new ResultadoColeta.ErroAutenticacao(e.motivo());
                }
                case Desfecho.IndisponivelDefinitivo d -> {
                    fila.liberar(chave, dono, agora.plus(politica.pausaFalha()));
                    return new ResultadoColeta.IndisponivelDefinitivo(d.motivo());
                }
            }

            List<Documento> ordenados = lote.documentos().stream()
                    .sorted(Comparator.comparing(Documento::nsu)).toList();
            Optional<Documento> semBlob = ordenados.stream().filter(d -> d.blobRef().isEmpty()).findFirst();
            if (semBlob.isPresent()) {
                // inv. 5: sem bruto gravado não há confirmação; o lote será relido
                fila.liberar(chave, dono, clock.instant().plus(politica.pausaFalha()));
                return new ResultadoColeta.FalhaGravacao(semBlob.get().nsu());
            }

            List<EntradaLedger> entradas = ordenados.stream()
                    .map(d -> new EntradaLedger(d.nsu(), d.statusNsu(), d.blobRef(), Optional.of(d.schema())))
                    .toList();
            List<MensagemOutbox> mensagens = ordenados.stream()
                    .map(d -> codec.codificar(chave, d)).toList();

            ResultadoCas cas = repositorio.confirmarLote(
                    new ConfirmacaoLote(posicao, lote.proximoCursor(), lote.ultNsu(), entradas, mensagens));
            switch (cas) {
                case ResultadoCas.Aplicado a ->
                        posicao = new PosicaoColeta(chave, lote.proximoCursor(), lote.ultNsu(), a.novaVersao());
                case ResultadoCas.ConflitoDeVersao x -> {
                    fila.liberar(chave, dono, clock.instant().plus(politica.pausaFalha()));
                    return new ResultadoColeta.ConflitoDeVersao(x.versaoAtual());
                }
                case ResultadoCas.RetrocessoRecusado x -> {
                    fila.liberar(chave, dono, clock.instant().plus(politica.pausaFalha()));
                    return new ResultadoColeta.RetrocessoRecusado(x.ultNsuAtual());
                }
            }
            paginas++;
            documentos += ordenados.size();

            if (!lote.temMais()) {
                fila.liberar(chave, dono, clock.instant().plus(politica.pausaPadrao()));
                return new ResultadoColeta.Concluida(paginas, documentos);
            }
            if (paginas >= politica.maxPaginas()) {
                fila.liberar(chave, dono, clock.instant());
                return new ResultadoColeta.LimiteDePaginas(paginas, documentos);
            }
        }
    }

    private Optional<Duration> recuperarBuracos(PosicaoColeta posicao, String dono) {
        if (recuperar.isEmpty() || !politica.recuperacao().ligada()) {
            return Optional.empty();
        }
        ResultadoRecuperacao r = recuperar.get().executar(posicao, dono);
        return r.limiteAtingido();
    }

    private static Tentativa tentativaDe(ChaveColeta chave, Cursor cursor, BuscarLoteResultado lote,
                                         Instant inicio, Instant fim, String dono) {
        int qtdDocs = lote.documentos() == null ? 0 : lote.documentos().size();
        long duracaoMs = Math.max(0, Duration.between(inicio, fim).toMillis());
        return new Tentativa(chave, TipoConsulta.DISTRIBUICAO, inicio,
                Optional.ofNullable(cursor).map(Cursor::token),
                Optional.ofNullable(lote.proximoCursor()).map(Cursor::token),
                Optional.empty(), Tentativa.nomeDe(lote.desfecho()), qtdDocs, duracaoMs, dono);
    }
}
