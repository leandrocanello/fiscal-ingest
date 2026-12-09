package br.com.doc.ingest.adapter.nfe;

import br.com.doc.ingest.adapter.nfe.cert.CarregadorPfx;
import br.com.doc.ingest.adapter.nfe.cert.CertificadoCarregado;
import br.com.doc.ingest.adapter.nfe.doczip.DocZipDecodificado;
import br.com.doc.ingest.adapter.nfe.doczip.DocZipDecoder;
import br.com.doc.ingest.adapter.nfe.evento.EnvioManifestacao;
import br.com.doc.ingest.adapter.nfe.mapping.CStatMapper;
import br.com.doc.ingest.adapter.nfe.mapping.TradutorRespostaDistDfe;
import br.com.doc.ingest.adapter.nfe.soap.ContratoDistDfe;
import br.com.doc.ingest.adapter.nfe.soap.DocZip;
import br.com.doc.ingest.adapter.nfe.soap.EnvelopeDistDfe;
import br.com.doc.ingest.adapter.nfe.soap.LeitorRespostaDistDfe;
import br.com.doc.ingest.adapter.nfe.soap.RetDistDfeInt;
import br.com.doc.ingest.adapter.nfe.soap.TipoAmbiente;
import br.com.doc.ingest.adapter.nfe.transporte.FornecedorTransporte;
import br.com.doc.ingest.adapter.nfe.transporte.ResultadoTransporte;
import br.com.doc.ingest.adapter.nfe.transporte.TransporteSoap;
import br.com.doc.ingest.domain.adapter.AdapterDescriptor;
import br.com.doc.ingest.domain.adapter.BuscarLoteResultado;
import br.com.doc.ingest.domain.adapter.BuscarUmResultado;
import br.com.doc.ingest.domain.adapter.Capacidades;
import br.com.doc.ingest.domain.adapter.ContextoConsulta;
import br.com.doc.ingest.domain.adapter.Credencial;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.adapter.ManifestarResultado;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.adapter.TipoManifestacao;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.ledger.StatusNsu;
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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Adapter da distribuição de DF-e do Ambiente Nacional (distNSU).
 *
 * <p>Fluxo do {@code buscarLote}: monta o distDFeInt, envia pelo {@link TransporteSoap}, grava o envelope
 * bruto no {@link BlobStore} antes de interpretar (inv. 5), lê o {@code retDistDFeInt}, grava cada docZip
 * descompactado (sha256 na chave, inv. 7) e devolve só metadado + {@code BlobRef} + {@link Desfecho} (inv. 3 e 4).
 *
 * <p>Só manifesta quando recebe o endpoint do NFeRecepcaoEvento, que é outro serviço ({@link EnvioManifestacao}).
 */
public final class NfeNacionalAdapter implements SourceAdapter {

    private static final String MODELO_NFE = "55";
    private static final Desfecho TEMPORARIO = new Desfecho.IndisponivelTemporario(Duration.ofMinutes(5));
    private static final Desfecho SEM_CREDENCIAL = new Desfecho.ErroAutenticacao("adapter não autenticado");
    private static final Desfecho CURSOR_INCONSISTENTE = new Desfecho.IndisponivelDefinitivo("cursor inconsistente");

    private final FonteId fonte;
    private final TipoAmbiente ambiente;
    private final URI endpoint;
    private final BlobStore blobs;
    private final Clock relogio;
    private final FornecedorTransporte fornecedor;
    private final TradutorRespostaDistDfe tradutor = new TradutorRespostaDistDfe(new CStatMapper());
    private final DocZipDecoder decoder = new DocZipDecoder();

    private final EnvioManifestacao envioManifestacao;

    private volatile TransporteSoap transporte;
    private volatile CertificadoCarregado certificado;

    public NfeNacionalAdapter(FonteId fonte, TipoAmbiente ambiente, URI endpoint, BlobStore blobs, Clock relogio,
                              FornecedorTransporte fornecedor) {
        this(fonte, ambiente, endpoint, blobs, relogio, fornecedor, null);
    }

    public NfeNacionalAdapter(FonteId fonte, TipoAmbiente ambiente, URI endpoint, BlobStore blobs, Clock relogio,
                              FornecedorTransporte fornecedor, URI endpointEvento) {
        this.fonte = Objects.requireNonNull(fonte, "fonte");
        this.ambiente = Objects.requireNonNull(ambiente, "ambiente");
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.blobs = Objects.requireNonNull(blobs, "blobs");
        this.relogio = Objects.requireNonNull(relogio, "relogio");
        this.fornecedor = Objects.requireNonNull(fornecedor, "fornecedor");
        this.envioManifestacao = endpointEvento == null ? null
                : new EnvioManifestacao(fonte, ambiente, endpointEvento, blobs, relogio);
    }

    @Override
    public AdapterDescriptor descritor() {
        return new AdapterDescriptor(fonte, new Capacidades(true, true, envioManifestacao != null, false));
    }

    /**
     * Guarda o transporte (com o SSLContext) e, se manifesta, o certificado aberto para assinar;
     * a {@link Credencial} não fica retida no adapter.
     */
    @Override
    public void autenticar(Credencial credencial) {
        CertificadoCarregado aberto = envioManifestacao != null ? new CarregadorPfx().carregar(credencial) : null;
        this.transporte = fornecedor.para(credencial);
        this.certificado = aberto;
    }

    @Override
    public BuscarLoteResultado buscarLote(ContextoConsulta contexto, Cursor cursor) {
        Nsu entrada = CursorNsu.nsu(cursor);
        TransporteSoap atual = transporte;
        if (atual == null) {
            return semAvanco(cursor, entrada, SEM_CREDENCIAL, Optional.empty());
        }
        Cnpj cnpj = contexto.cnpj();
        Instant agora = relogio.instant();

        Consulta consulta = consultar(atual, cnpj, agora,
                EnvelopeDistDfe.soap12DistNsu(ambiente, cnpj, entrada));
        Desfecho desfecho = consulta.desfecho();
        Optional<BlobRef> refEnvelope = consulta.envelope();
        // inv. 1: só Ok/Vazio mudam o cursor; o ultNSU da resposta é ignorado nos demais casos
        if (consulta.retorno().isEmpty()) {
            return semAvanco(cursor, entrada, desfecho, refEnvelope);
        }
        RetDistDfeInt ret = consulta.retorno().get();

        Nsu ultNsu;
        Nsu maxNsu;
        try {
            ultNsu = nsuDe(ret.getUltNSU());
            maxNsu = nsuDe(ret.getMaxNSU());
        } catch (RuntimeException e) {
            return semAvanco(cursor, entrada, TEMPORARIO, refEnvelope);
        }
        if (ultNsu.ehMenorQue(entrada)) {
            return semAvanco(cursor, entrada, CURSOR_INCONSISTENTE, refEnvelope);
        }
        if (desfecho instanceof Desfecho.Vazio) {
            return new BuscarLoteResultado(List.of(), CursorNsu.de(ultNsu), ultNsu, false, desfecho, refEnvelope);
        }

        // DA-14: docZip corrompido ou falha do BlobStore derrubam o lote inteiro (o envelope já está guardado)
        List<Documento> documentos = new ArrayList<>();
        List<DocZip> docZips = ret.getDocumentos() != null ? ret.getDocumentos() : List.of();
        try {
            for (DocZip docZip : docZips) {
                documentos.add(gravarDocZip(cnpj, docZip, agora));
            }
        } catch (RuntimeException e) {
            return semAvanco(cursor, entrada, TEMPORARIO, refEnvelope);
        }

        return new BuscarLoteResultado(List.copyOf(documentos), CursorNsu.de(ultNsu), ultNsu,
                ultNsu.ehMenorQue(maxNsu), desfecho, refEnvelope);
    }

    /**
     * Resultado interno de uma consulta ao distDFe. {@code retorno} só vem preenchido quando a leitura foi
     * válida e o desfecho é {@code Ok} ou {@code Vazio}.
     */
    private record Consulta(Desfecho desfecho, Optional<BlobRef> envelope, Optional<RetDistDfeInt> retorno) {
    }

    /** Envia, grava o envelope antes de interpretar (inv. 5), traduz transporte/HTTP e lê o retDistDFeInt. */
    private Consulta consultar(TransporteSoap atual, Cnpj cnpj, Instant agora, byte[] envelopeSoap) {
        ResultadoTransporte resultado = atual.enviar(endpoint, ContratoDistDfe.ACTION, envelopeSoap);
        if (!(resultado instanceof ResultadoTransporte.RespostaHttp http)) {
            return new Consulta(tradutor.deTransporte(resultado).orElseThrow(), Optional.empty(), Optional.empty());
        }

        // inv. 5: todo corpo HTTP é guardado antes de qualquer interpretação
        byte[] corpo = http.corpo();
        String shaEnvelope = Sha256.hex(corpo);
        BlobRef envelope;
        try {
            envelope = blobs.gravar(
                    ChavesBlobPull.envelope(fonte, ambiente, cnpj, agora, shaEnvelope), corpo, shaEnvelope);
        } catch (RuntimeException e) {
            return new Consulta(TEMPORARIO, Optional.empty(), Optional.empty());
        }
        Optional<BlobRef> refEnvelope = Optional.of(envelope);

        Optional<Desfecho> deHttp = tradutor.deTransporte(http);
        if (deHttp.isPresent()) {
            return new Consulta(deHttp.get(), refEnvelope, Optional.empty());
        }

        LeitorRespostaDistDfe.Resultado leitura = LeitorRespostaDistDfe.ler(corpo);
        Desfecho desfecho = tradutor.deLeitura(leitura);
        if (!(leitura instanceof LeitorRespostaDistDfe.Valida valida)
                || !(desfecho instanceof Desfecho.Ok || desfecho instanceof Desfecho.Vazio)) {
            return new Consulta(desfecho, refEnvelope, Optional.empty());
        }
        return new Consulta(desfecho, refEnvelope, Optional.of(valida.retorno()));
    }

    /** Decodifica o docZip e grava o XML (chave com sha256, inv. 7); devolve só metadado + BlobRef. */
    private Documento gravarDocZip(Cnpj cnpj, DocZip docZip, Instant agora) {
        return gravarDecodificado(cnpj, decoder.decodificar(docZip), agora);
    }

    private Documento gravarDecodificado(Cnpj cnpj, DocZipDecodificado decodificado, Instant agora) {
        String sha = Sha256.hex(decodificado.xml());
        BlobRef ref = blobs.gravar(ChavesBlobPull.documento(fonte, ambiente, cnpj, decodificado.nsu(), sha),
                decodificado.xml(), sha);
        return new Documento(idDe(cnpj, decodificado.nsu()), fonte, cnpj, MODELO_NFE,
                decodificado.nsu(), agora, decodificado.tipo().name(),
                Objects.toString(decodificado.schemaBruto(), ""),
                decodificado.tipo().statusSugerido().orElse(StatusNsu.DESCARTADO),
                Optional.empty(), Optional.of(ref));
    }

    /** Nenhum documento, cursor e ultNSU de entrada (inv. 1 e 5). */
    private static BuscarLoteResultado semAvanco(Cursor cursor, Nsu entrada, Desfecho desfecho,
                                                 Optional<BlobRef> envelope) {
        return new BuscarLoteResultado(List.of(), cursor, entrada, false, desfecho, envelope);
    }

    /** consNSU (gap-fill): não recebe nem devolve cursor, então não mexe no estado do lote (inv. 1). */
    @Override
    public BuscarUmResultado buscarUm(FonteId fonteConsultada, Cnpj cnpj, Nsu nsu) {
        if (!this.fonte.equals(fonteConsultada)) {
            throw new IllegalArgumentException("fonte diferente da deste adapter");
        }
        return consultarPontual(cnpj, EnvelopeDistDfe.soap12ConsNsu(ambiente, cnpj, nsu), Optional.of(nsu));
    }

    /** consChNFe: devolve o documento da chave pedida (fora da porta do domínio, DA-20). */
    public BuscarUmResultado buscarPorChave(ContextoConsulta contexto, ChaveAcessoNfe chave) {
        Objects.requireNonNull(chave, "chave");
        Cnpj cnpj = contexto.cnpj();
        BuscarUmResultado r = consultarPontual(
                cnpj, EnvelopeDistDfe.soap12ConsChNFe(ambiente, cnpj, chave.valor()), Optional.empty());
        // a chave pedida identifica o documento devolvido
        return new BuscarUmResultado(r.documento().map(d -> new Documento(d.id(), d.fonte(), d.cnpjDestinatario(),
                d.modelo(), d.nsu(), d.recebidoEm(), d.tipoConteudo(), d.schema(), d.statusNsu(), Optional.of(chave.valor()), d.blobRef())),
                r.desfecho());
    }

    private BuscarUmResultado consultarPontual(Cnpj cnpj, byte[] envelopeSoap, Optional<Nsu> nsuPedido) {
        TransporteSoap atual = transporte;
        if (atual == null) {
            return new BuscarUmResultado(Optional.empty(), SEM_CREDENCIAL);
        }
        Instant agora = relogio.instant();
        Consulta consulta = consultar(atual, cnpj, agora, envelopeSoap);
        if (consulta.retorno().isEmpty() || consulta.desfecho() instanceof Desfecho.Vazio) {
            return new BuscarUmResultado(Optional.empty(), consulta.desfecho());
        }
        // DA-21: um pontual 138 traz exatamente 1 docZip (e, no consNSU, do NSU pedido)
        List<DocZip> docZips = consulta.retorno().get().getDocumentos();
        if (docZips == null || docZips.size() != 1) {
            return new BuscarUmResultado(Optional.empty(), TEMPORARIO);
        }
        try {
            DocZipDecodificado decodificado = decoder.decodificar(docZips.get(0));
            if (nsuPedido.isPresent() && !nsuPedido.get().equals(decodificado.nsu())) {
                return new BuscarUmResultado(Optional.empty(), TEMPORARIO);
            }
            return new BuscarUmResultado(Optional.of(gravarDecodificado(cnpj, decodificado, agora)), consulta.desfecho());
        } catch (RuntimeException e) {
            return new BuscarUmResultado(Optional.empty(), TEMPORARIO);
        }
    }

    @Override
    public Optional<ManifestarResultado> manifestar(ContextoConsulta contexto, String chaveAcesso, TipoManifestacao tipo) {
        if (envioManifestacao == null) {
            return Optional.empty();
        }
        return Optional.of(envioManifestacao.enviar(transporte, certificado, contexto.cnpj(), chaveAcesso, tipo));
    }

    private static Nsu nsuDe(String valor) {
        return new Nsu(Long.parseLong(valor.strip()));
    }

    /** Id determinístico: o mesmo NSU da mesma fonte/ambiente/CNPJ sempre dá o mesmo documento. */
    private UUID idDe(Cnpj cnpj, Nsu nsu) {
        String base = fonte.id() + "|" + ambiente.name() + "|" + cnpj.valor() + "|" + nsu.valor();
        return UUID.nameUUIDFromBytes(base.getBytes(StandardCharsets.UTF_8));
    }
}
