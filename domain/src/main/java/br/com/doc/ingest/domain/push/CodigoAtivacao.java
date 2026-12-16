package br.com.doc.ingest.domain.push;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;

/**
 * Código de ativação de uso único do agente (DA-113): 16 caracteres do alfabeto Crockford base32 (sem
 * {@code I L O U}), 80 bits, exibido como {@code XXXX-XXXX-XXXX-XXXX}. Maiúsculas e minúsculas valem igual;
 * hífen e espaço são ignorados. O banco guarda só o {@link #hash()} (SHA-256 hex da forma normalizada, sem
 * hífens). O código fica em {@code char[]}, nunca vira {@code String} e não aparece em {@link #toString()}
 * (inv. 13).
 */
public final class CodigoAtivacao {

    static final String ALFABETO = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int TAMANHO = 16;
    private static final int GRUPO = 4;

    /** Forma normalizada: 16 caracteres maiúsculos do alfabeto, sem separadores. */
    private final char[] normalizado;
    private final String hash;

    private CodigoAtivacao(char[] normalizado) {
        this.normalizado = normalizado;
        this.hash = CredencialAgente.hashDe(normalizado);
    }

    /** Gera um código novo, com cada caractere sorteado uniformemente no alfabeto (5 bits cada). */
    public static CodigoAtivacao gerar(SecureRandom aleatorio) {
        char[] c = new char[TAMANHO];
        for (int i = 0; i < TAMANHO; i++) {
            c[i] = ALFABETO.charAt(aleatorio.nextInt(ALFABETO.length()));
        }
        return new CodigoAtivacao(c);
    }

    /**
     * Normaliza o que o agente digitou ou recebeu. Devolve vazio (sem lançar) se o tamanho, descontados
     * hífens e espaços, não for 16 ou se houver caractere fora do alfabeto. Não altera o {@code char[]} recebido.
     */
    public static Optional<CodigoAtivacao> normalizar(char[] entrada) {
        if (entrada == null) {
            return Optional.empty();
        }
        char[] c = new char[TAMANHO];
        int n = 0;
        for (char bruto : entrada) {
            if (bruto == '-' || bruto == ' ') {
                continue;
            }
            char maiusculo = (bruto >= 'a' && bruto <= 'z') ? (char) (bruto - 'a' + 'A') : bruto;
            if (n == TAMANHO || ALFABETO.indexOf(maiusculo) < 0) {
                Arrays.fill(c, '\0');
                return Optional.empty();
            }
            c[n++] = maiusculo;
        }
        if (n != TAMANHO) {
            Arrays.fill(c, '\0');
            return Optional.empty();
        }
        return Optional.of(new CodigoAtivacao(c));
    }

    /** Cópia do código no formato {@code XXXX-XXXX-XXXX-XXXX}; quem recebe deve zerá-la depois do uso. */
    public char[] codigo() {
        char[] formatado = new char[TAMANHO + TAMANHO / GRUPO - 1];
        int j = 0;
        for (int i = 0; i < TAMANHO; i++) {
            if (i > 0 && i % GRUPO == 0) {
                formatado[j++] = '-';
            }
            formatado[j++] = normalizado[i];
        }
        return formatado;
    }

    /** SHA-256 hex minúsculo da forma normalizada (16 caracteres, sem hífens). */
    public String hash() {
        return hash;
    }

    @Override
    public String toString() {
        return "CodigoAtivacao[***]";
    }
}
