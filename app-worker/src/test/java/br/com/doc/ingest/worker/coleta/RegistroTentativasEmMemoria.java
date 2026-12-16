package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.RegistroTentativas;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Nsu;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Dublê em memória do {@code ledger_tentativa}, com as mesmas regras de contagem do {@code JdbiRegistroTentativas}. */
public final class RegistroTentativasEmMemoria implements RegistroTentativas {

    public final List<Tentativa> tentativas = new CopyOnWriteArrayList<>();

    @Override
    public long registrar(Tentativa tentativa) {
        tentativas.add(tentativa);
        return tentativas.size();
    }

    @Override
    public int pontuaisDesde(ChaveColeta chave, Instant desde) {
        return (int) tentativas.stream()
                .filter(t -> t.chave().equals(chave) && t.tipo().ehPontual() && !t.iniciadaEm().isBefore(desde))
                .count();
    }

    @Override
    public int pontuaisGlobaisDesde(Ambiente ambiente, Instant desde) {
        return (int) tentativas.stream()
                .filter(t -> t.chave().ambiente() == ambiente && t.tipo().ehPontual()
                        && !t.iniciadaEm().isBefore(desde))
                .count();
    }

    @Override
    public Map<Nsu, List<Instant>> vaziosPorNsu(ChaveColeta chave) {
        Map<Nsu, List<Instant>> vazios = new TreeMap<>();
        tentativas.stream()
                .filter(t -> t.chave().equals(chave) && t.tipo() == TipoConsulta.CONS_NSU
                        && "Vazio".equals(t.desfecho()) && t.nsuPedido().isPresent())
                .forEach(t -> vazios.computeIfAbsent(t.nsuPedido().get(), k -> new ArrayList<>()).add(t.iniciadaEm()));
        vazios.replaceAll((k, v) -> v.stream().sorted().toList());
        return vazios;
    }
}
