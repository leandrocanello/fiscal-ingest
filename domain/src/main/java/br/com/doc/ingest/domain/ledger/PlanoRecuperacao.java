package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.model.Nsu;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Decide, de forma pura, quais NSUs de buraco consultar por consNSU neste ciclo (E3-S11).
 *
 * <p>Regras:
 * <ul>
 *   <li>nunca pede NSU acima do {@code ultNsu} da posição (inv. 1) nem fora das faixas de buraco;</li>
 *   <li>orçamento = {@code min(porCnpj − usadosCnpj, global − usadosGlobal)}, nunca negativo (D2);</li>
 *   <li>NSU com Vazio há menos de {@code intervaloEntreVazios} fica de fora; com {@code maxVazios} ou mais,
 *       vira "esgotado" e não é mais consultado (D4);</li>
 *   <li>ordem crescente; as faixas só são expandidas até o orçamento acabar (escala, §1.4).</li>
 * </ul>
 */
public final class PlanoRecuperacao {

    /** NSUs a consultar agora e NSUs esgotados (para o relatório), ambos em ordem crescente. */
    public record Resultado(List<Nsu> aConsultar, List<Nsu> esgotados) {
        public Resultado {
            aConsultar = List.copyOf(aConsultar);
            esgotados = List.copyOf(esgotados);
        }
    }

    private PlanoRecuperacao() {
    }

    public static Resultado calcular(List<FaixaNsu> faixas, Nsu ultNsu, Map<Nsu, List<Instant>> vaziosPorNsu,
                                     int usadosCnpj, int usadosGlobal, Instant agora,
                                     PoliticaRecuperacao politica) {
        Objects.requireNonNull(faixas, "faixas");
        Objects.requireNonNull(ultNsu, "ultNsu");
        Objects.requireNonNull(vaziosPorNsu, "vaziosPorNsu");
        Objects.requireNonNull(agora, "agora");
        Objects.requireNonNull(politica, "politica");

        List<FaixaNsu> ordenadas = faixas.stream().sorted(Comparator.comparing(FaixaNsu::de)).toList();

        List<Nsu> esgotados = vaziosPorNsu.entrySet().stream()
                .filter(e -> e.getValue().size() >= politica.maxVazios())
                .map(Map.Entry::getKey)
                .filter(n -> dentro(ordenadas, n))
                .sorted()
                .toList();

        long orcamento = Math.max(0, Math.min(
                (long) politica.porCnpjPorHora() - usadosCnpj,
                (long) politica.globalPorHora() - usadosGlobal));
        List<Nsu> aConsultar = new ArrayList<>();
        if (!politica.ligada() || orcamento == 0) {
            return new Resultado(aConsultar, esgotados);
        }

        long proximoLivre = 0; // evita repetir NSU se faixas se sobrepuserem
        for (FaixaNsu f : ordenadas) {
            long de = Math.max(f.de().valor(), proximoLivre);
            long ate = Math.min(f.ate().valor(), ultNsu.valor());
            for (long v = de; v <= ate && aConsultar.size() < orcamento; v++) {
                Nsu nsu = new Nsu(v);
                if (podeConsultar(vaziosPorNsu.getOrDefault(nsu, List.of()), agora, politica)) {
                    aConsultar.add(nsu);
                }
                if (v == Long.MAX_VALUE) break;
            }
            if (aConsultar.size() >= orcamento || f.ate().valor() >= ultNsu.valor()) {
                break;
            }
            proximoLivre = Math.max(proximoLivre, f.ate().valor() + 1);
        }
        return new Resultado(aConsultar, esgotados);
    }

    private static boolean podeConsultar(List<Instant> vazios, Instant agora, PoliticaRecuperacao politica) {
        if (vazios.size() >= politica.maxVazios()) {
            return false;
        }
        Instant limite = agora.minus(politica.intervaloEntreVazios());
        return vazios.stream().noneMatch(t -> t.isAfter(limite));
    }

    private static boolean dentro(List<FaixaNsu> faixas, Nsu nsu) {
        for (FaixaNsu f : faixas) {
            if (!nsu.ehMenorQue(f.de()) && !nsu.ehMaiorQue(f.ate())) {
                return true;
            }
        }
        return false;
    }
}
