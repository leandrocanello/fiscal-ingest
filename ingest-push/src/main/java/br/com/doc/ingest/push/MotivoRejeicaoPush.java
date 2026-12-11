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
    XML_PROFUNDO,
    /** ZIP com mais entradas que o limite. */
    ZIP_ENTRADAS,
    /** ZIP que descompacta além do total permitido ou com razão de compressão suspeita. */
    ZIP_BOMBA,
    /** ZIP dentro de ZIP (DA-73: o agente já abre os ZIPs locais). */
    ZIP_ANINHADO,
    /** ZIP corrompido ou truncado. */
    ZIP_INVALIDO
}
