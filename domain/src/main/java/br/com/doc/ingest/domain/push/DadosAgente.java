package br.com.doc.ingest.domain.push;

/**
 * O que o agente declara de si na ativação (§10.4). Entrada não confiável (inv. 9): todos os campos são
 * obrigatórios e limitados ao tamanho das colunas.
 */
public record DadosAgente(String nome, String so, String versao) {

    public static final int MAX_NOME = AgentePendente.MAX_NOME;
    public static final int MAX_SO = 64;
    public static final int MAX_VERSAO = 64;

    public DadosAgente {
        exigir(nome, "nome", MAX_NOME);
        exigir(so, "so", MAX_SO);
        exigir(versao, "versao", MAX_VERSAO);
    }

    private static void exigir(String valor, String campo, int maximo) {
        if (valor == null || valor.isBlank()) {
            throw new IllegalArgumentException(campo + " do agente em branco");
        }
        if (valor.length() > maximo) {
            throw new IllegalArgumentException(campo + " do agente acima de " + maximo + " caracteres");
        }
    }
}
