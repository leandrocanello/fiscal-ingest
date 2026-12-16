package br.com.doc.ingest.api.agente;

/** CNPJ inválido, inexistente ou fora das empresas do agente: o mesmo 404, sem ecoar o CNPJ (inv. 9). */
class EmpresaNaoEncontradaException extends RuntimeException {

    EmpresaNaoEncontradaException() {
        super("empresa não encontrada", null, false, false);
    }
}
