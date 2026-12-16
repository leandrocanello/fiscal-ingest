package br.com.doc.ingest.api.agente;

/** Código inválido, desconhecido, expirado ou já usado: sempre o mesmo 401 (sem oráculo; DA-112). */
class CodigoAtivacaoRecusadoException extends RuntimeException {

    CodigoAtivacaoRecusadoException() {
        super("código de ativação recusado", null, false, false);
    }
}
