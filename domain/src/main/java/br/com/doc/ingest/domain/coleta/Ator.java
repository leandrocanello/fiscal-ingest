package br.com.doc.ingest.domain.coleta;

/** Quem pede a transição de estado. Só o operador tira uma chave de {@code ERRO_DEFINITIVO}. */
public enum Ator {
    SISTEMA,
    OPERADOR
}
