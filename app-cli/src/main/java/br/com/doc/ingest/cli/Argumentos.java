package br.com.doc.ingest.cli;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Opções {@code --chave valor} de um subcomando (parser manual, DA-96). */
public final class Argumentos {

    private static final Map<String, List<String>> OBRIGATORIAS = Map.of(
            "preparar", List.of(),
            "tenant", List.of("nome"),
            "empresa", List.of("tenant", "cnpj", "razao-social", "tipo", "ambiente"),
            "consentimento", List.of("tenant", "empresa", "finalidade", "evidencia", "operador"),
            "certificado", List.of("tenant", "empresa", "pfx", "operador"));

    /** Opções que nunca podem vir no argv (segredo apareceria em {@code ps} e no histórico, inv. 13). */
    private static final Set<String> PROIBIDAS = Set.of("senha");

    private final Map<String, String> valores;

    private Argumentos(Map<String, String> valores) {
        this.valores = valores;
    }

    public static Set<String> subcomandos() {
        return OBRIGATORIAS.keySet();
    }

    public static List<String> obrigatorias(String subcomando) {
        return OBRIGATORIAS.getOrDefault(subcomando, List.of());
    }

    /** @throws IllegalArgumentException com mensagem sem valores de opção (nunca ecoa segredo). */
    public static Argumentos interpretar(String subcomando, List<String> opcoes) {
        Map<String, String> valores = new LinkedHashMap<>();
        for (int i = 0; i < opcoes.size(); i += 2) {
            String chave = opcoes.get(i);
            if (!chave.startsWith("--") || chave.length() <= 2) {
                throw new IllegalArgumentException("argumento inesperado (esperava --opcao valor)");
            }
            String nome = chave.substring(2);
            if (PROIBIDAS.contains(nome)) {
                throw new IllegalArgumentException("--" + nome + " não é aceita no argv; use a variável de ambiente "
                        + "ou o console");
            }
            if (i + 1 >= opcoes.size()) {
                throw new IllegalArgumentException("a opção --" + nome + " precisa de um valor");
            }
            valores.put(nome, opcoes.get(i + 1));
        }
        for (String obrigatoria : obrigatorias(subcomando)) {
            if (!valores.containsKey(obrigatoria)) {
                throw new IllegalArgumentException("falta a opção --" + obrigatoria);
            }
        }
        return new Argumentos(Map.copyOf(valores));
    }

    public Optional<String> valor(String nome) {
        return Optional.ofNullable(valores.get(nome));
    }
}
