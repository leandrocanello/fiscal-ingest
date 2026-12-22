package br.com.doc.ingest.adapter.nfse;

import br.com.doc.ingest.adapter.nfse.doc.ArquivoXmlDecoder;
import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn;
import br.com.doc.ingest.adapter.nfse.mapping.TradutorRespostaAdn;
import br.com.doc.ingest.adapter.nfse.transporte.FornecedorTransporteRest;
import br.com.doc.ingest.adapter.nfse.transporte.ResultadoHttp;
import br.com.doc.ingest.adapter.nfse.transporte.TransporteRest;
import br.com.doc.ingest.domain.adapter.AdapterDescriptor;
import br.com.doc.ingest.domain.adapter.BuscarLoteResultado;
import br.com.doc.ingest.domain.adapter.BuscarUmResultado;
import br.com.doc.ingest.domain.adapter.Capacidades;
import br.com.doc.ingest.domain.adapter.ContextoConsulta;
import br.com.doc.ingest.domain.adapter.Credencial;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Adapter da distribuição de DF-e do ADN da NFS-e (E6-S02; ADR-032).
 *
 * <p>{@code buscarLote}: {@code GET {base}/{nsu do cursor}?cnpjConsulta={cnpj}&lote=true}; grava o JSON bruto
 * antes de interpretar (inv. 5); traduz HTTP e códigos {@code E*} em {@link Desfecho} ({@link TradutorRespostaAdn},
 * inv. 4); descarta itens com NSU ≤ cursor (DA-124, inv. 1); grava cada {@code ArquivoXml} descompactado com o
 * sha256 na chave (inv. 7) e devolve só metadado + {@code BlobRef} (inv. 3).
 */
public final class NfseAdnAdapter implements SourceAdapter {

    private static final String MODELO_NFSE = "NFSE";
    private static final Desfecho TEMPORARIO = new Desfecho.IndisponivelTemporario(Duration.ofMinutes(5));
    private static final Desfecho SEM_CREDENCIAL = new Desfecho.ErroAutenticacao("adapter não autenticado");
    private static final Desfecho SEM_PONTUAL =
            new Desfecho.IndisponivelDefinitivo("consulta pontual não suportada");
    private static final int MAX_DIGITOS_CURSOR = 18;

    private final FonteId fonte;
    private final Ambiente ambiente;
    private final URI base;
    private final BlobStore blobs;
    private final Clock relogio;
    private final FornecedorTransporteRest fornecedor;
    private final ArquivoXmlDecoder decoder;
    private final LeitorRespostaAdn leitor = new LeitorRespostaAdn();
    private final TradutorRespostaAdn tradutor = new TradutorRespostaAdn();

    private volatile TransporteRest transporte;

    public NfseAdnAdapter(FonteId fonte, Ambiente ambiente, URI base, BlobStore blobs, Clock relogio,
                          FornecedorTransporteRest fornecedor, int tetoDecoderBytes) {
        this.fonte = Objects.requireNonNull(fonte, "fonte");
        this.ambiente = Objects.requireNonNull(ambiente, "ambiente");
        this.base = Objects.requireNonNull(base, "base");
        this.blobs = Objects.requireNonNull(blobs, "blobs");
        this.relogio = Objects.requireNonNull(relogio, "relogio");
        this.fornecedor = Objects.requireNonNull(fornecedor, "fornecedor");
        this.decoder = new ArquivoXmlDecoder(tetoDecoderBytes);
    }

    @Override
    public AdapterDescriptor descritor() {
        return new AdapterDescriptor(fonte, new Capacidades(true, false, false, false));
    }

    /** Guarda só o transporte (com o SSLContext); a {@link Credencial} não fica retida no adapter. */
    @Override
    public void autenticar(Credencial credencial) {
        this.transporte = fornecedor.para(credencial);
    }

    @Override
    public BuscarLoteResultado buscarLote(ContextoConsulta contexto, Cursor cursor) {
        Nsu entrada = nsuDe(cursor);
        TransporteRest atual = transporte;
        if (atual == null) {
            return semAvanco(cursor, entrada, SEM_CREDENCIAL, Optional.empty());
        }
        Cnpj cnpj = contexto.cnpj();
        Instant agora = relogio.instant();

        ResultadoHttp resultado = atual.buscar(UrlConsultaAdn.de(base, entrada, cnpj));
        if (!(resultado instanceof ResultadoHttp.RespostaHttp http)) {
            return semAvanco(cursor, entrada, tradutor.deTransporte(resultado).orElseThrow(), Optional.empty());
        }

        // inv. 5: todo corpo HTTP é guardado antes de qualquer interpretação
        byte[] corpo = http.corpo();
        String shaEnvelope = Sha256.hex(corpo);
        Optional<BlobRef> envelope;
        try {
            envelope = Optional.of(blobs.gravar(
                    ChavesBlobAdn.envelope(fonte, ambiente, cnpj, agora, shaEnvelope), corpo, shaEnvelope));
        } catch (RuntimeException e) {
            return semAvanco(cursor, entrada, TEMPORARIO, Optional.empty());
        }

        Optional<Desfecho> deHttp = tradutor.deTransporte(http);
        if (deHttp.isPresent()) {
            return semAvanco(cursor, entrada, deHttp.get(), envelope);
        }
        LeitorRespostaAdn.Resultado leitura = leitor.ler(corpo);
        Desfecho desfecho = tradutor.deLeitura(http.status(), leitura);
        if (!(desfecho instanceof Desfecho.Ok) || !(leitura instanceof LeitorRespostaAdn.Valida valida)) {
            return semAvanco(cursor, entrada, desfecho, envelope);
        }

        // DA-124: o NSU pedido pode vir de novo; só passa o que é maior que o cursor, um por NSU, em ordem
        Map<Nsu, LeitorRespostaAdn.ItemLote> novos = new TreeMap<>();
        for (LeitorRespostaAdn.ItemLote item : valida.itens()) {
            if (item.nsu().valor() > entrada.valor()) {
                novos.putIfAbsent(item.nsu(), item);
            }
        }
        if (novos.isEmpty()) {
            return semAvanco(cursor, entrada, new Desfecho.Vazio(), envelope);
        }

        // como a DA-14: ArquivoXml corrompido ou falha do BlobStore derrubam o lote inteiro (o envelope já está guardado)
        List<Documento> documentos = new ArrayList<>(novos.size());
        try {
            for (LeitorRespostaAdn.ItemLote item : novos.values()) {
                documentos.add(gravarItem(cnpj, item, agora));
            }
        } catch (RuntimeException e) {
            return semAvanco(cursor, entrada, TEMPORARIO, envelope);
        }
        Nsu ultimo = documentos.get(documentos.size() - 1).nsu();
        return new BuscarLoteResultado(List.copyOf(documentos), cursorDe(ultimo), ultimo, true, desfecho, envelope);
    }

    private Documento gravarItem(Cnpj cnpj, LeitorRespostaAdn.ItemLote item, Instant agora) {
        byte[] xml = decoder.decodificar(item.nsu(), item.arquivoXml());
        String sha = Sha256.hex(xml);
        BlobRef ref = blobs.gravar(ChavesBlobAdn.documento(fonte, ambiente, cnpj, item.nsu(), sha), xml, sha);
        String tipo = item.tipoDocumento();
        return new Documento(idDe(cnpj, item.nsu()), fonte, cnpj, MODELO_NFSE, item.nsu(), agora, tipo, tipo,
                statusDe(tipo), Optional.empty(), Optional.of(ref));
    }

    /** {@code NFSE} → BAIXADO; {@code EVENTO} → EVENTO; outro → DESCARTADO (o blob fica gravado). [VALIDAR] E6-S04. */
    private static StatusNsu statusDe(String tipoDocumento) {
        return switch (tipoDocumento.strip().toUpperCase(Locale.ROOT)) {
            case "NFSE" -> StatusNsu.BAIXADO;
            case "EVENTO" -> StatusNsu.EVENTO;
            default -> StatusNsu.DESCARTADO;
        };
    }

    /** Nenhum documento, cursor e ultNSU de entrada (inv. 1 e 5). */
    private static BuscarLoteResultado semAvanco(Cursor cursor, Nsu entrada, Desfecho desfecho,
                                                 Optional<BlobRef> envelope) {
        return new BuscarLoteResultado(List.of(), cursor, entrada, false, desfecho, envelope);
    }

    /** A consulta pontual do ADN fica para uma subetapa futura: responde sem ir à rede. */
    @Override
    public BuscarUmResultado buscarUm(FonteId fonteConsultada, Cnpj cnpj, Nsu nsu) {
        return new BuscarUmResultado(Optional.empty(), SEM_PONTUAL);
    }

    /** Token do cursor = NSU em decimal; vazio = 0 (mesma convenção do adapter da NF-e). Só o adapter interpreta. */
    private static Nsu nsuDe(Cursor cursor) {
        String token = cursor.token();
        if (token.isEmpty()) {
            return new Nsu(0);
        }
        if (token.length() > MAX_DIGITOS_CURSOR || !token.chars().allMatch(c -> c >= '0' && c <= '9')) {
            // não ecoa o token: vem de estado persistido e pode estar corrompido com qualquer conteúdo
            throw new IllegalArgumentException("token de cursor inválido para NSU (tamanho " + token.length() + ")");
        }
        return new Nsu(Long.parseLong(token));
    }

    private static Cursor cursorDe(Nsu nsu) {
        return new Cursor(Long.toString(nsu.valor()));
    }

    /** Id determinístico: o mesmo NSU da mesma fonte/ambiente/CNPJ sempre dá o mesmo documento. */
    private UUID idDe(Cnpj cnpj, Nsu nsu) {
        String chave = fonte.id() + "|" + ambiente.name() + "|" + cnpj.valor() + "|" + nsu.valor();
        return UUID.nameUUIDFromBytes(chave.getBytes(StandardCharsets.UTF_8));
    }
}
