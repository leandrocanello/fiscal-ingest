package br.com.doc.ingest.api.agente;

/** Parâmetro de consulta fora da faixa ou não numérico: 400 de corpo fixo, sem ecoar o valor. */
class ParametroInvalidoException extends RuntimeException {

    ParametroInvalidoException() {
        super("parâmetro inválido", null, false, false);
    }
}
