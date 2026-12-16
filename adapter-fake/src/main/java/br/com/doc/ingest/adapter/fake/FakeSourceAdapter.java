package br.com.doc.ingest.adapter.fake;

import br.com.doc.ingest.domain.adapter.*;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Adapter FAKE em memoria - implementa SourceAdapter para testar o core sem SEFAZ.
 *
 * <p>Permite pre-carregar documentos por CNPJ e simula as operacoes do adapter:
 * <ul>
 *   <li>buscarLote: devolve os documentos pre-carregados para o CNPJ</li>
 *   <li>buscarUm: busca por NSU especifico entre os pre-carregados</li>
 *   <li>autenticar: no-op (nao faz nada)</li>
 * </ul>
 *
 * <p>Cursor do fake = {@code ultNsu} decimal ({@code ""} = 0, DA-19): so devolve NSU maior que o cursor;
 * {@code Vazio} devolve o cursor e o NSU de entrada.
 *
 * <p>Este adapter NAO deve ser usado em producao. Serve apenas para testes do core.
 */
public class FakeSourceAdapter implements SourceAdapter {

    private final FonteId fonteId;
    private final Map<Cnpj, List<Documento>> documentosPorCnpj = new ConcurrentHashMap<>();

    private final Map<Cnpj, Desfecho> desfechosProgramados = new ConcurrentHashMap<>();

    private final BlobStore blobStore;
    private final int tamanhoPagina;
    private final Map<Cnpj, List<Cursor>> cursoresPorCnpj = new ConcurrentHashMap<>();
    private final Map<Cnpj, Long> maiorServido = new ConcurrentHashMap<>();
    private final Map<Cnpj, List<Nsu>> pontuaisPorCnpj = new ConcurrentHashMap<>();
    private final Map<Cnpj, Deque<Instant>> pontuaisAceitos = new ConcurrentHashMap<>();
    private final Map<Cnpj, java.util.Set<Nsu>> ocultosNoLote = new ConcurrentHashMap<>();
    private volatile boolean estrito;
    private volatile Clock clock = Clock.systemUTC();

    /** Pontuais aceitos por CNPJ consultado por hora no modo estrito (~20/h, §3.2 [VALIDAR]). */
    public static final int PONTUAIS_POR_HORA = 20;

    public FakeSourceAdapter(FonteId fonteId) {
        this(fonteId, null, Integer.MAX_VALUE);
    }

    /** @param blobStore opcional (null = sem bruto); @param tamanhoPagina maximo de documentos por lote */
    public FakeSourceAdapter(FonteId fonteId, BlobStore blobStore, int tamanhoPagina) {
        if (tamanhoPagina < 1) {
            throw new IllegalArgumentException("tamanhoPagina deve ser >= 1");
        }
        this.fonteId = fonteId;
        this.blobStore = blobStore;
        this.tamanhoPagina = tamanhoPagina;
    }

    /**
     * Modo estrito: cursor menor que o maior ja servido para o CNPJ devolve LimiteAtingido(1h) (simula o 656).
     * Nas pontuais: mais de {@link #PONTUAIS_POR_HORA} por CNPJ na ultima hora (pelo {@code Clock}) devolve
     * LimiteAtingido(1h); NSU acima do maior ja servido devolve IndisponivelDefinitivo (simula o 589).
     */
    public void modoEstrito(boolean ligado) {
        this.estrito = ligado;
    }

    /** Relogio usado para contar as pontuais por hora no modo estrito. */
    public void usarRelogio(Clock relogio) {
        this.clock = Objects.requireNonNull(relogio, "relogio");
    }

    /** NSUs pedidos por buscarUm para o CNPJ, na ordem das chamadas (inclusive os recusados). */
    public List<Nsu> nsusPontuaisPedidos(Cnpj cnpj) {
        return List.copyOf(pontuaisPorCnpj.getOrDefault(cnpj, List.of()));
    }

    /**
     * Buraco programado: o NSU deixa de ser servido por buscarLote (o lote "pula" o numero) e so e
     * devolvido por buscarUm. Serve para testar a recuperacao de buracos por consulta pontual.
     */
    public void ocultarNoLote(Cnpj cnpj, Nsu nsu) {
        ocultosNoLote.computeIfAbsent(cnpj, k -> ConcurrentHashMap.newKeySet()).add(nsu);
    }

    /** Cursores recebidos por buscarLote para o CNPJ, na ordem das chamadas. */
    public List<Cursor> cursoresRecebidos(Cnpj cnpj) {
        return List.copyOf(cursoresPorCnpj.getOrDefault(cnpj, List.of()));
    }

    /**
     * Grava o XML sintetico no blob store (grave primeiro) e pre-carrega o documento com o schema bruto.
     * Status do NSU: schema com "res" no inicio = RESUMO; com "Evento" = EVENTO; o resto = BAIXADO.
     */
    public void preCarregarXml(Cnpj cnpj, Nsu nsu, String schema, byte[] xml) {
        if (blobStore == null) {
            throw new IllegalStateException("preCarregarXml exige BlobStore");
        }
        String sha = Sha256.hex(xml);
        BlobRef ref = blobStore.gravar("fake/" + cnpj.valor() + "/" + nsu.valor() + "-" + sha + ".xml", xml, sha);
        StatusNsu status = schema.startsWith("res") && !schema.contains("Evento") ? StatusNsu.RESUMO
                : schema.contains("Evento") ? StatusNsu.EVENTO : StatusNsu.BAIXADO;
        Documento doc = new Documento(UUID.randomUUID(), fonteId, cnpj, "55", nsu, Instant.EPOCH,
                schema, schema, status, Optional.empty(), Optional.of(ref));
        documentosPorCnpj.compute(cnpj, (k, atual) -> {
            List<Documento> lista = atual == null ? new ArrayList<>() : new ArrayList<>(atual);
            lista.add(doc);
            return lista;
        });
    }

    /**
     * Pre-carrega documentos para um CNPJ (para configurar cenarios de teste).
     */
    public void preCarregar(Cnpj cnpj, List<Documento> documentos) {
        documentosPorCnpj.put(cnpj, new ArrayList<>(documentos));
    }

    /**
     * Programa um desfecho de falha para o CNPJ: buscarLote devolve-o sem documentos e sem avancar o cursor.
     * {@code null} remove a programacao. {@code Ok} e {@code Vazio} nao sao falhas e sao rejeitados.
     */
    public void programarDesfecho(Cnpj cnpj, Desfecho desfecho) {
        if (desfecho == null) {
            desfechosProgramados.remove(cnpj);
            return;
        }
        if (desfecho instanceof Desfecho.Ok || desfecho instanceof Desfecho.Vazio) {
            throw new IllegalArgumentException("so desfechos de falha podem ser programados: " + desfecho);
        }
        desfechosProgramados.put(cnpj, desfecho);
    }

    @Override
    public AdapterDescriptor descritor() {
        return new AdapterDescriptor(
                fonteId,
                new Capacidades(true, true, true, false)
        );
    }

    @Override
    public void autenticar(Credencial credencial) {
        // FAKE: no-op
    }

    @Override
    public BuscarLoteResultado buscarLote(ContextoConsulta contexto, Cursor cursor) {
        long entrada = nsuDoCursor(cursor);
        cursoresPorCnpj.computeIfAbsent(contexto.cnpj(), k -> new CopyOnWriteArrayList<>()).add(cursor);
        if (estrito && entrada < maiorServido.getOrDefault(contexto.cnpj(), 0L)) {
            return new BuscarLoteResultado(List.of(), cursor, new Nsu(entrada), false,
                    new Desfecho.LimiteAtingido(Duration.ofHours(1)));
        }
        Desfecho programado = desfechosProgramados.get(contexto.cnpj());
        if (programado != null) {
            return new BuscarLoteResultado(List.of(), cursor, new Nsu(entrada), false, programado);
        }
        List<Documento> novos = documentosPorCnpj.getOrDefault(contexto.cnpj(), List.of()).stream()
                .filter(d -> d.nsu().valor() > entrada)
                .filter(d -> !ocultosNoLote.getOrDefault(contexto.cnpj(), java.util.Set.of()).contains(d.nsu()))
                .sorted(Comparator.comparing(Documento::nsu))
                .toList();
        boolean temMais = novos.size() > tamanhoPagina;
        if (temMais) {
            novos = novos.subList(0, tamanhoPagina);
        }

        if (novos.isEmpty()) {
            return new BuscarLoteResultado(List.of(), cursor, new Nsu(entrada), false, new Desfecho.Vazio());
        }

        Nsu ultNsu = novos.stream().map(Documento::nsu).max(Comparator.naturalOrder()).orElseThrow();
        maiorServido.merge(contexto.cnpj(), ultNsu.valor(), Math::max);
        return new BuscarLoteResultado(
                novos,
                new Cursor(Long.toString(ultNsu.valor())),
                ultNsu,
                temMais,
                new Desfecho.Ok()
        );
    }

    /** Cursor do fake = ultNsu decimal; "" equivale a 0 (DA-19). */
    private static long nsuDoCursor(Cursor cursor) {
        String token = cursor.token();
        if (token.isEmpty()) {
            return 0;
        }
        try {
            return Long.parseLong(token);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("cursor do fake deve ser decimal: " + token, e);
        }
    }

    @Override
    public BuscarUmResultado buscarUm(FonteId fonte, Cnpj cnpj, Nsu nsu) {
        pontuaisPorCnpj.computeIfAbsent(cnpj, k -> new CopyOnWriteArrayList<>()).add(nsu);
        if (estrito) {
            Optional<Desfecho> recusa = recusaEstrita(cnpj, nsu);
            if (recusa.isPresent()) {
                return new BuscarUmResultado(Optional.empty(), recusa.get());
            }
        }
        List<Documento> documentos = documentosPorCnpj.getOrDefault(cnpj, List.of());

        Optional<Documento> encontrado = documentos.stream()
                .filter(d -> d.nsu().equals(nsu))
                .findFirst();

        if (encontrado.isPresent()) {
            return new BuscarUmResultado(encontrado, new Desfecho.Ok());
        }

        return new BuscarUmResultado(Optional.empty(), new Desfecho.Vazio());
    }

    /** Limite por hora (656) primeiro; depois NSU acima do maior servido (589). So aceitas contam. */
    private Optional<Desfecho> recusaEstrita(Cnpj cnpj, Nsu nsu) {
        Instant agora = clock.instant();
        Instant limiteJanela = agora.minus(Duration.ofHours(1));
        Deque<Instant> aceitos = pontuaisAceitos.computeIfAbsent(cnpj, k -> new ArrayDeque<>());
        synchronized (aceitos) {
            while (!aceitos.isEmpty() && !aceitos.peekFirst().isAfter(limiteJanela)) {
                aceitos.pollFirst();
            }
            if (aceitos.size() >= PONTUAIS_POR_HORA) {
                return Optional.of(new Desfecho.LimiteAtingido(Duration.ofHours(1)));
            }
            aceitos.addLast(agora);
        }
        if (nsu.valor() > maiorServido.getOrDefault(cnpj, 0L)) {
            return Optional.of(new Desfecho.IndisponivelDefinitivo("NSU acima do maximo (fake, simula 589)"));
        }
        return Optional.empty();
    }
}
