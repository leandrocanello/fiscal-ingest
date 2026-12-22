package br.com.doc.ingest.adapter.nfse;

import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * Layout das chaves de blob da coleta do ADN (§8.1; DA-126). Determinístico, sem tenant e sempre com o sha256
 * do conteúdo (inv. 7). Usa o {@link Ambiente} do domínio e o envelope é JSON.
 *
 * <pre>
 * raw/pull/{fonte}/{ambiente}/{cnpj}/{aaaa}/{mm}/{dd}/{sha256}.envelope.json   (data em UTC)
 * raw/pull/{fonte}/{ambiente}/{cnpj}/nsu/{nsu com 15 dígitos}-{sha256}.xml
 * </pre>
 */
public final class ChavesBlobAdn {

    private ChavesBlobAdn() {
    }

    public static String envelope(FonteId fonte, Ambiente ambiente, Cnpj cnpj, Instant recebidoEm, String sha256) {
        var data = recebidoEm.atOffset(ZoneOffset.UTC).toLocalDate();
        return String.format(Locale.ROOT, "%s/%04d/%02d/%02d/%s.envelope.json",
                prefixo(fonte, ambiente, cnpj), data.getYear(), data.getMonthValue(), data.getDayOfMonth(), sha256);
    }

    public static String documento(FonteId fonte, Ambiente ambiente, Cnpj cnpj, Nsu nsu, String sha256) {
        return String.format(Locale.ROOT, "%s/nsu/%015d-%s.xml", prefixo(fonte, ambiente, cnpj), nsu.valor(), sha256);
    }

    private static String prefixo(FonteId fonte, Ambiente ambiente, Cnpj cnpj) {
        return "raw/pull/" + fonte.id() + "/" + ambiente.name() + "/" + cnpj.valor();
    }
}
