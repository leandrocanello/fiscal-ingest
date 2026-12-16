package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;

import java.time.Duration;
import java.util.Objects;

/**
 * Parâmetros do coletor de um CNPJ, todos configuráveis (§6.7).
 *
 * @param pausaPadrao  espera até a próxima coleta quando não há mais páginas
 * @param janelaVazio  bloqueio aplicado quando a fonte devolve {@code Vazio} (≈1h)
 * @param lease        duração do lease a cada renovação
 * @param maxPaginas   páginas por coleta antes de devolver o CNPJ à fila (fairness)
 * @param pausaFalha   espera após falha de gravação ou de infraestrutura
 * @param recuperacao  recuperação de buracos por consNSU antes da distribuição (E3-S11); desligada por padrão (D5)
 */
public record PoliticaColeta(Duration pausaPadrao, Duration janelaVazio, Duration lease,
                             int maxPaginas, Duration pausaFalha, PoliticaRecuperacao recuperacao) {

    /** Sem recuperação de buracos ({@link PoliticaRecuperacao#PADRAO}, desligada). */
    public PoliticaColeta(Duration pausaPadrao, Duration janelaVazio, Duration lease,
                          int maxPaginas, Duration pausaFalha) {
        this(pausaPadrao, janelaVazio, lease, maxPaginas, pausaFalha, PoliticaRecuperacao.PADRAO);
    }

    public PoliticaColeta {
        Objects.requireNonNull(recuperacao, "recuperacao");
        exigirPositiva(pausaPadrao, "pausaPadrao");
        exigirPositiva(janelaVazio, "janelaVazio");
        exigirPositiva(lease, "lease");
        exigirPositiva(pausaFalha, "pausaFalha");
        if (maxPaginas <= 0) {
            throw new IllegalArgumentException("maxPaginas deve ser positivo: " + maxPaginas);
        }
    }

    private static void exigirPositiva(Duration d, String nome) {
        Objects.requireNonNull(d, nome);
        if (d.isZero() || d.isNegative()) {
            throw new IllegalArgumentException(nome + " deve ser positiva: " + d);
        }
    }
}
