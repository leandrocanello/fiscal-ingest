package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.coleta.ChaveColeta;

import java.time.Instant;

/** Porta de leitura do relatório de NSU por CNPJ consultado (E3-S11). Só lê; não altera nada. */
public interface ConsultaRelatorioNsu {

    /** Monta o relatório; as tentativas com erro contam a partir de {@code desde}. */
    RelatorioNsu gerar(ChaveColeta chave, Instant desde);
}
