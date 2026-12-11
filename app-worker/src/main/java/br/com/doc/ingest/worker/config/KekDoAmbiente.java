package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.certvault.KekLocal;

import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

/**
 * Monta a {@link KekLocal} do self-host a partir de {@code FISCAL_COFRE_KEK_ID} e {@code FISCAL_COFRE_KEK_BASE64}
 * (DA-93). Falta ou valor inválido impede a subida; as mensagens nomeiam a variável e nunca o valor (inv. 13).
 */
final class KekDoAmbiente {

    static final String VAR_ID = "FISCAL_COFRE_KEK_ID";
    static final String VAR_BASE64 = "FISCAL_COFRE_KEK_BASE64";
    private static final int TAMANHO_BYTES = 32;

    private KekDoAmbiente() {
    }

    static KekLocal ler(String id, String base64) {
        if (id == null || id.isBlank() || base64 == null || base64.isBlank()) {
            throw new IllegalStateException(VAR_ID + " e " + VAR_BASE64
                    + " são obrigatórias: sem KEK o cofre não abre certificados");
        }
        byte[] chave;
        try {
            chave = Base64.getDecoder().decode(base64.strip());
        } catch (IllegalArgumentException e) {
            // sem a causa: a mensagem do decoder pode citar o caractere recebido
            throw new IllegalStateException(VAR_BASE64 + " não é base64 válido");
        }
        try {
            if (chave.length != TAMANHO_BYTES) {
                throw new IllegalStateException(VAR_BASE64 + " deve ter " + TAMANHO_BYTES + " bytes decodificados");
            }
            return new KekLocal(id.strip(), Map.of(id.strip(), chave));
        } finally {
            Arrays.fill(chave, (byte) 0);
        }
    }
}
