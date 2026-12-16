package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Nsu;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Porta da trilha de consultas ({@code ledger_tentativa}, append-only). Também é a base do orçamento
 * persistente das consultas pontuais, que vale entre workers (D2, E3-S11).
 */
public interface RegistroTentativas {

    /** Grava a tentativa e devolve o id da linha. */
    long registrar(Tentativa tentativa);

    /** Consultas pontuais (consNSU + consChNFe) do CNPJ consultado iniciadas em {@code desde} ou depois. */
    int pontuaisDesde(ChaveColeta chave, Instant desde);

    /** Consultas pontuais de todos os CNPJs do ambiente iniciadas em {@code desde} ou depois (teto global). */
    int pontuaisGlobaisDesde(Ambiente ambiente, Instant desde);

    /** Para cada NSU pedido por consNSU que respondeu {@code Vazio}, os instantes dessas tentativas, em ordem. */
    Map<Nsu, List<Instant>> vaziosPorNsu(ChaveColeta chave);
}
