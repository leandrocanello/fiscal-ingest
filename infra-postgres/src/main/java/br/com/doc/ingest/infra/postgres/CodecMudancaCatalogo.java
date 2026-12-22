package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.feed.MudancaCatalogo;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;

/**
 * Monta a mensagem {@code catalogo.mudancas} (§8.2; chave = empresa) a partir de uma {@link MudancaCatalogo}.
 * O JSON é escrito à mão: só números, nome de enum e {@code Instant.toString()}, nada a escapar e
 * nenhum texto livre nem XML (DA-76). O sequenciador lê os campos com os operadores {@code jsonb}.
 */
final class CodecMudancaCatalogo {

    static final String TOPICO = MudancaCatalogo.TOPICO;
    static final int VERSAO_SCHEMA = 1;

    private CodecMudancaCatalogo() {
    }

    static MensagemOutbox codificar(MudancaCatalogo m) {
        String payload = "{\"tenant_id\":" + m.tenantId()
                + ",\"empresa_id\":" + m.empresaId()
                + ",\"documento_id\":" + m.documentoId()
                + ",\"arquivo_id\":" + m.arquivoId()
                + ",\"tipo\":\"" + m.tipo().name() + "\""
                + ",\"ocorrido_em\":\"" + m.ocorridoEm() + "\"}";
        return new MensagemOutbox(TOPICO, Long.toString(m.empresaId()), VERSAO_SCHEMA,
                m.chaveIdempotencia(), payload);
    }
}
