package br.com.doc.ingest.api.agente;

/** Bearer ausente, desconhecido, revogado ou que não é de agente: sempre o mesmo 401 (DA-112). */
class AgenteNaoAutenticadoException extends RuntimeException {

    AgenteNaoAutenticadoException() {
        super("agente não autenticado", null, false, false);
    }
}
