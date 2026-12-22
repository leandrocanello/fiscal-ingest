package br.com.doc.ingest.adapter.nfse;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Nsu;
import java.net.URI;
import java.util.Objects;

/**
 * Monta a URL da distribuição por NSU do ADN: {@code {base}/{nsu}?cnpjConsulta={cnpj}&lote=true}.
 *
 * <p>O NSU do caminho é exatamente o do cursor (DA-124: o adapter descarta os itens com NSU ≤
 * cursor). Sempre envia {@code cnpjConsulta} e nunca {@code cpfConsulta} (FONTES §16.2; E2244).
 * O formato de {@code lote=true} é [VALIDAR] no smoke E6-S04.
 */
public final class UrlConsultaAdn {

    private UrlConsultaAdn() {
    }

    public static URI de(URI base, Nsu nsu, Cnpj cnpj) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(nsu, "nsu");
        Objects.requireNonNull(cnpj, "cnpj");
        if (base.getRawQuery() != null || base.getRawFragment() != null) {
            throw new IllegalArgumentException("base do ADN não pode ter query nem fragmento");
        }
        String texto = base.toString();
        String semBarra = texto.endsWith("/") ? texto.substring(0, texto.length() - 1) : texto;
        // Cnpj é canônico ([A-Z0-9]{12}[0-9]{2}): não precisa de escape na query.
        return URI.create(semBarra + "/" + nsu.valor() + "?cnpjConsulta=" + cnpj.valor() + "&lote=true");
    }
}
