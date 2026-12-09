package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.adapter.BuscarLoteResultado;
import br.com.doc.ingest.domain.adapter.ContextoConsulta;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.ConfirmacaoLote;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.FilaColeta;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.coleta.ResultadoCas;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Coleta um CNPJ já reivindicado (§6.7). Decide só por {@link Desfecho}; o XML nunca passa por
 * aqui, só metadado e {@code BlobRef} (inv. 3 e 4). Ledger, cursor e outbox vão na mesma
 * confirmação (inv. 5, ADR-015).
 */
public final class ColetorDeCnpj {

    private final SourceAdapter adapter;
    private final EstadoColetaRepositorio repositorio;
    private final FilaColeta fila;
    private final CodecDocsColetados codec;
    private final Clock clock;
    private final PoliticaColeta politica;

    public ColetorDeCnpj(SourceAdapter adapter, EstadoColetaRepositorio repositorio, FilaColeta fila,
                         CodecDocsColetados codec, Clock clock, PoliticaColeta politica) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio");
        this.fila = Objects.requireNonNull(fila, "fila");
        this.codec = Objects.requireNonNull(codec, "codec");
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

        while (true) {
            if (!fila.renovar(chave, dono, politica.lease())) {
                return new ResultadoColeta.PerdeuLease();
            }
            Cursor cursor = posicao.cursor();
            BuscarLoteResultado lote = adapter.buscarLote(contexto, cursor);

            if (!(lote.desfecho() instanceof Desfecho.Ok)) {
                throw new UnsupportedOperationException("desfecho ainda não tratado: " + lote.desfecho());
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
                default -> throw new UnsupportedOperationException("resultado do CAS ainda não tratado: " + cas);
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
}
