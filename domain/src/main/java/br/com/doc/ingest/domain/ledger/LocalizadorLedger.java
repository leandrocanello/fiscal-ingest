package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Nsu;

import java.util.OptionalLong;

/** Porta de consulta: id da linha do ledger para um NSU de uma coleta (usado pela proveniência). */
public interface LocalizadorLedger {

    OptionalLong idDoNsu(ChaveColeta chave, Nsu nsu);
}
