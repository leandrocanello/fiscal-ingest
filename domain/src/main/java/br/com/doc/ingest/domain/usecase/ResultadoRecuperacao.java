package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.model.Nsu;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Resultado de uma rodada de recuperação de buracos (E3-S11).
 *
 * @param recuperados    NSUs baixados e registrados no ledger (com mensagem no outbox)
 * @param pendentes      NSUs que continuam buraco aberto: consultados sem sucesso (Vazio, falha, Ok sem bruto)
 *                       ou não consultados porque a rodada parou
 * @param foraDoPrazo    NSUs que a fonte indicou como indisponíveis definitivamente (gravados FORA_PRAZO)
 * @param esgotados      NSUs que já atingiram o máximo de Vazios e esperam decisão humana (D4)
 * @param limiteAtingido espera pedida pela fonte quando a consulta pontual bateu no limite (D3)
 */
public record ResultadoRecuperacao(
    List<Nsu> recuperados,
    List<Nsu> pendentes,
    List<Nsu> foraDoPrazo,
    List<Nsu> esgotados,
    Optional<Duration> limiteAtingido
) {
    public ResultadoRecuperacao {
        recuperados = List.copyOf(recuperados);
        pendentes = List.copyOf(pendentes);
        foraDoPrazo = List.copyOf(foraDoPrazo);
        esgotados = List.copyOf(esgotados);
        Objects.requireNonNull(limiteAtingido, "limiteAtingido");
    }

    /** Nada a recuperar (ou recuperação desligada). */
    public static ResultadoRecuperacao vazio() {
        return new ResultadoRecuperacao(List.of(), List.of(), List.of(), List.of(), Optional.empty());
    }
}
