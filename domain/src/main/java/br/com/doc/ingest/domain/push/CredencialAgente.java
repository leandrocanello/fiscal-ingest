package br.com.doc.ingest.domain.push;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Credencial opaca do agente (DA-70): 32 bytes aleatórios em base64url sem padding, com prefixo
 * {@value #PREFIXO}. O banco guarda só o SHA-256 hex ({@code agente.credencial_hash}); SHA-256 basta porque o
 * token tem 256 bits de entropia (não é senha). O token fica em {@code char[]} para poder ser zerado e nunca
 * aparece em {@link #toString()} (inv. 13).
 */
public final class CredencialAgente {

    public static final String PREFIXO = "fia_";
    private static final int BYTES_ALEATORIOS = 32;

    private final char[] token;
    private final String hash;

    private CredencialAgente(char[] token) {
        this.token = token;
        this.hash = hashDe(token);
    }

    /** Gera uma credencial nova; o token é mostrado uma vez ao agente e só o {@link #hash()} é gravado. */
    public static CredencialAgente gerar(SecureRandom aleatorio) {
        byte[] bruto = new byte[BYTES_ALEATORIOS];
        aleatorio.nextBytes(bruto);
        byte[] codificado = Base64.getUrlEncoder().withoutPadding().encode(bruto);
        char[] token = new char[PREFIXO.length() + codificado.length];
        PREFIXO.getChars(0, PREFIXO.length(), token, 0);
        for (int i = 0; i < codificado.length; i++) {
            token[PREFIXO.length() + i] = (char) codificado[i];
        }
        Arrays.fill(bruto, (byte) 0);
        Arrays.fill(codificado, (byte) 0);
        return new CredencialAgente(token);
    }

    /** SHA-256 hex minúsculo dos bytes UTF-8 do token, sem criar {@code String} com o token. */
    public static String hashDe(char[] token) {
        if (token == null || token.length == 0) {
            throw new IllegalArgumentException("token vazio");
        }
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(CharBuffer.wrap(token));
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(bytes.duplicate());
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível no JDK", e);
        } finally {
            if (bytes.hasArray()) {
                Arrays.fill(bytes.array(), (byte) 0);
            }
        }
    }

    /** Cópia do token; quem recebe deve zerá-la depois do uso. */
    public char[] token() {
        return token.clone();
    }

    /** Zera o token em memória (ex.: ativação recusada); o {@link #hash()} continua disponível. */
    public void zerar() {
        Arrays.fill(token, '\0');
    }

    public String hash() {
        return hash;
    }

    @Override
    public String toString() {
        return "CredencialAgente[token=***]";
    }
}
