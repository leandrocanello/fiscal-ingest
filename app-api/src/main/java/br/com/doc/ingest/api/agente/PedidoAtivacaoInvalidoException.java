package br.com.doc.ingest.api.agente;

/** Corpo da ativação malformado, incompleto, longo demais ou acima do limite: 400 de corpo fixo. */
class PedidoAtivacaoInvalidoException extends RuntimeException {

    PedidoAtivacaoInvalidoException() {
        super("pedido de ativação inválido", null, false, false);
    }
}
