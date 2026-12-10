package br.com.doc.ingest.push;

/**
 * Motivo de rejeição de um arquivo recebido por push. É só um código: nunca carrega trecho do
 * conteúdo, para não vazar dado pessoal em log ou resposta (inv. 13).
 */
public enum MotivoRejeicaoPush {
    /** DOCTYPE, declaração ou referência de entidade (XXE, billion laughs). */
    XML_INSEGURO,
    /** Sintaxe ou codificação inválida. */
    XML_MALFORMADO,
    /** Aninhamento de elementos acima do limite de profundidade. */
    XML_PROFUNDO
}
