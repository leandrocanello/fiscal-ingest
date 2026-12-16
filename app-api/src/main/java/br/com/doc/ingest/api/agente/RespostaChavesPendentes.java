package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.catalogo.ChaveSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/**
 * Corpo do 200 das chaves de saída pendentes (DA-112), em snake_case. Só metadado da chave: sem
 * {@code documento_id}, {@code blob_ref}, destinatário ou XML (inv. 3 e 13). {@code proximo_apos} some na
 * última página.
 */
@JsonPropertyOrder({"itens", "proximo_apos"})
@JsonInclude(JsonInclude.Include.NON_NULL)
record RespostaChavesPendentes(@JsonProperty("itens") List<Item> itens,
                               @JsonProperty("proximo_apos") Long proximoApos) {

    @JsonPropertyOrder({"chave", "modelo", "serie", "numero", "situacao", "conhecida_desde", "xml_so_declarado"})
    record Item(@JsonProperty("chave") String chave,
                @JsonProperty("modelo") String modelo,
                @JsonProperty("serie") int serie,
                @JsonProperty("numero") long numero,
                @JsonProperty("situacao") String situacao,
                @JsonProperty("conhecida_desde") String conhecidaDesde,
                @JsonProperty("xml_so_declarado") boolean xmlSoDeclarado) {

        static Item de(ChaveSaidaSemXml c) {
            return new Item(c.chave().valor(), c.modelo(), c.serie(), c.numero(), c.situacao().name(),
                    c.conhecidaDesde().toString(), c.xmlSoDeclarado());
        }
    }

    static RespostaChavesPendentes de(PaginaChavesSaida pagina) {
        return new RespostaChavesPendentes(pagina.itens().stream().map(Item::de).toList(),
                pagina.proximoApos().orElse(null));
    }
}
