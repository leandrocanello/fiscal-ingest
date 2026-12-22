package br.com.doc.ingest.adapter.nfse.json;

import br.com.doc.ingest.domain.model.Nsu;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Lê o corpo JSON da distribuição do ADN sem interpretar códigos (isso é do {@code TradutorRespostaAdn}).
 *
 * <p>Formato do sucesso {@code [VALIDAR]} (FONTES §16.2): {@code LoteDFe[]} com {@code NSU}, {@code TipoDocumento} e
 * {@code ArquivoXml} (gzip+base64), em PascalCase. {@code Erros[{Codigo, Descricao}]} segue o manual (§16.1).
 * A {@code Descricao} não é guardada no resultado (inv. 13): o bruto já está no blob. Campos desconhecidos são
 * ignorados; leitura por {@link JsonNode}, sem bind para classes de domínio. A entrada não é confiável: profundidade
 * e tamanho de string limitados por {@link StreamReadConstraints} (DA-123).
 */
public final class LeitorRespostaAdn {

    /** Padrão de profundidade: o formato esperado tem 3 níveis; folga larga, mas finita. */
    public static final int PROFUNDIDADE_MAXIMA_PADRAO = 32;
    /** Padrão de tamanho de string: um {@code ArquivoXml} em base64; o transporte já limita o corpo inteiro. */
    public static final int TAMANHO_STRING_MAXIMO_PADRAO = 32 * 1024 * 1024;

    private final ObjectMapper mapper;

    public LeitorRespostaAdn() {
        this(PROFUNDIDADE_MAXIMA_PADRAO, TAMANHO_STRING_MAXIMO_PADRAO);
    }

    public LeitorRespostaAdn(int profundidadeMaxima, int tamanhoStringMaximo) {
        if (profundidadeMaxima < 1 || tamanhoStringMaximo < 1) {
            throw new IllegalArgumentException("limites do leitor devem ser positivos");
        }
        JsonFactory fabrica = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(profundidadeMaxima)
                        .maxStringLength(tamanhoStringMaximo)
                        .build())
                .build();
        this.mapper = new ObjectMapper(fabrica)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true);
    }

    public Resultado ler(byte[] corpo) {
        Objects.requireNonNull(corpo, "corpo");
        JsonNode raiz;
        try {
            raiz = mapper.readTree(corpo);
        } catch (IOException | RuntimeException e) {
            // A mensagem do Jackson pode citar trechos do corpo: não é propagada (inv. 13).
            return new Invalida("JSON ilegível ou acima dos limites");
        }
        if (raiz == null || !raiz.isObject()) {
            return new Invalida("raiz não é objeto JSON");
        }
        try {
            return new Valida(lerItens(raiz.get("LoteDFe")), lerErros(raiz.get("Erros")));
        } catch (EstruturaInvalida e) {
            return new Invalida(e.getMessage());
        }
    }

    private static List<ItemLote> lerItens(JsonNode lote) {
        if (ausente(lote)) {
            return List.of();
        }
        if (!lote.isArray()) {
            throw new EstruturaInvalida("LoteDFe não é lista");
        }
        List<ItemLote> itens = new ArrayList<>(lote.size());
        for (JsonNode item : lote) {
            if (!item.isObject()) {
                throw new EstruturaInvalida("item do LoteDFe não é objeto");
            }
            JsonNode arquivo = item.get("ArquivoXml");
            if (arquivo == null || !arquivo.isTextual()) {
                throw new EstruturaInvalida("item do LoteDFe sem ArquivoXml");
            }
            JsonNode tipo = item.get("TipoDocumento");
            String tipoDocumento = tipo != null && tipo.isTextual() ? tipo.textValue() : "";
            itens.add(new ItemLote(lerNsu(item.get("NSU")), tipoDocumento, arquivo.textValue()));
        }
        return itens;
    }

    private static Nsu lerNsu(JsonNode no) {
        long valor;
        if (no != null && no.isIntegralNumber() && no.canConvertToLong()) {
            valor = no.longValue();
        } else if (no != null && no.isTextual() && no.textValue().matches("[0-9]{1,18}")) {
            valor = Long.parseLong(no.textValue());
        } else {
            throw new EstruturaInvalida("item do LoteDFe com NSU ausente ou não numérico");
        }
        if (valor < 0) {
            throw new EstruturaInvalida("item do LoteDFe com NSU negativo");
        }
        return new Nsu(valor);
    }

    private static List<String> lerErros(JsonNode erros) {
        if (ausente(erros)) {
            return List.of();
        }
        if (!erros.isArray()) {
            throw new EstruturaInvalida("Erros não é lista");
        }
        List<String> codigos = new ArrayList<>(erros.size());
        for (JsonNode erro : erros) {
            JsonNode codigo = erro.isObject() ? erro.get("Codigo") : null;
            if (codigo == null || !codigo.isTextual() || codigo.textValue().isBlank()) {
                throw new EstruturaInvalida("erro sem Codigo");
            }
            codigos.add(codigo.textValue().strip());
        }
        return codigos;
    }

    private static boolean ausente(JsonNode no) {
        return no == null || no.isNull() || no.isMissingNode();
    }

    /** Resultado da leitura: corpo legível ({@link Valida}) ou não ({@link Invalida}). */
    public sealed interface Resultado permits Valida, Invalida {}

    /** Corpo legível. {@code erros} traz só os códigos ({@code E2220}, {@code E999}...), na ordem recebida. */
    public record Valida(List<ItemLote> itens, List<String> erros) implements Resultado {
        public Valida {
            itens = List.copyOf(itens);
            erros = List.copyOf(erros);
        }
    }

    /** Corpo ilegível ou fora do formato. {@code motivo} é texto fixo, nunca trecho do corpo (inv. 13). */
    public record Invalida(String motivo) implements Resultado {}

    /** Um item do {@code LoteDFe}. {@code arquivoXml} é o base64 bruto; o {@code toString} não o mostra. */
    public record ItemLote(Nsu nsu, String tipoDocumento, String arquivoXml) {
        public ItemLote {
            Objects.requireNonNull(nsu, "nsu");
            Objects.requireNonNull(tipoDocumento, "tipoDocumento");
            Objects.requireNonNull(arquivoXml, "arquivoXml");
        }

        @Override
        public String toString() {
            return "ItemLote[nsu=" + nsu.valor() + ", tipoDocumento=" + tipoDocumento
                    + ", arquivoXml=<" + arquivoXml.length() + " caracteres>]";
        }
    }

    private static final class EstruturaInvalida extends RuntimeException {
        EstruturaInvalida(String motivo) {
            super(motivo, null, false, false);
        }
    }
}
