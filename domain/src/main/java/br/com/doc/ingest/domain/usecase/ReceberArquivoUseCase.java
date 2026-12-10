package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.push.NovoRecebimento;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import br.com.doc.ingest.domain.push.PedidoRecebimento;
import br.com.doc.ingest.domain.push.RecebimentoRegistrado;
import br.com.doc.ingest.domain.push.Recebimentos;
import br.com.doc.ingest.domain.push.Sha256DivergenteException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Objects;

/**
 * Recebe um arquivo pela porta push (§6.4 passos 2–3): grava o bruto no blob store e só então registra o
 * recebimento (inv. 5). A chave do blob segue a §8.1, {@code raw/push/{tenant}/{aaaa}/{mm}/{dd}/{sha256}.bin}
 * com a data em UTC, e inclui o sha256 (inv. 7). Reenvio do mesmo conteúdo devolve o recebimento existente
 * ({@code novo=false}); em outro dia, o blob do reenvio fica órfão e é inofensivo (DA-75).
 *
 * <p>Não abre nem interpreta o conteúdo: a classificação é assíncrona (processor).
 */
public final class ReceberArquivoUseCase {

    private final BlobStore blobs;
    private final Recebimentos recebimentos;
    private final Clock clock;

    public ReceberArquivoUseCase(BlobStore blobs, Recebimentos recebimentos, Clock clock) {
        this.blobs = Objects.requireNonNull(blobs, "blobs");
        this.recebimentos = Objects.requireNonNull(recebimentos, "recebimentos");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @throws Sha256DivergenteException se o hash declarado não bate com o conteúdo (nada é gravado)
     * @throws br.com.doc.ingest.domain.blob.BlobIndisponivelException se o blob store falhar (nada é registrado)
     * @throws br.com.doc.ingest.domain.push.FalhaRecebimentoException se o registro falhar (reenvio é seguro)
     */
    public RecebimentoRegistrado receber(PedidoRecebimento pedido, byte[] conteudo) {
        Objects.requireNonNull(pedido, "pedido");
        if (conteudo == null || conteudo.length == 0) {
            throw new IllegalArgumentException("conteúdo vazio");
        }
        String sha256 = Sha256.hex(conteudo);
        if (pedido.sha256Declarado() != null
                && !pedido.sha256Declarado().toLowerCase(Locale.ROOT).equals(sha256)) {
            throw new Sha256DivergenteException();
        }
        Instant agora = clock.instant();
        OrigemAutenticada origem = pedido.origem();
        BlobRef blob = blobs.gravar(chave(origem.tenantId(), agora, sha256), conteudo, sha256);
        return recebimentos.registrar(new NovoRecebimento(origem.tenantId(), origem.canal(), origem.agenteId(),
                blob, conteudo.length, pedido.nomeOriginal(), pedido.caminhoOrigem(), agora));
    }

    static String chave(long tenantId, Instant instante, String sha256) {
        LocalDate dia = LocalDate.ofInstant(instante, ZoneOffset.UTC);
        return String.format(Locale.ROOT, "raw/push/%d/%04d/%02d/%02d/%s.bin",
                tenantId, dia.getYear(), dia.getMonthValue(), dia.getDayOfMonth(), sha256);
    }
}
