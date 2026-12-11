package br.com.doc.ingest.cli;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * ACs raiz ICP-Brasil para validar o .pfx no cadastro (DA-101). Lê {@code indice.txt} ({@code arquivo sha256})
 * do diretório {@code FISCAL_TRUSTSTORE} ou, sem ele, do recurso {@code icp-brasil/} do classpath (copiado do
 * adapter pelo Gradle: a CLI não depende do código do adapter). Mensagens nomeiam o arquivo, nunca o conteúdo.
 */
final class RaizesIcp {

    static final String VARIAVEL = "FISCAL_TRUSTSTORE";
    private static final String INDICE = "indice.txt";

    private RaizesIcp() {
    }

    static Set<X509Certificate> carregar(Map<String, String> env) {
        String valor = env.get(VARIAVEL);
        if (valor == null || valor.isBlank()) {
            return montar(nome -> {
                InputStream in = RaizesIcp.class.getClassLoader().getResourceAsStream("icp-brasil/" + nome);
                if (in == null) {
                    throw new IllegalStateException("arquivo do truststore ausente: " + nome);
                }
                return in;
            });
        }
        Path dir = Path.of(valor);
        if (!Files.isDirectory(dir)) {
            throw new IllegalStateException(VARIAVEL + " deve apontar para um diretório com indice.txt");
        }
        return montar(nome -> {
            try {
                return Files.newInputStream(dir.resolve(nome));
            } catch (IOException e) {
                throw new IllegalStateException("arquivo do truststore ausente ou ilegível: " + nome);
            }
        });
    }

    private interface Abridor extends Function<String, InputStream> {
    }

    private static Set<X509Certificate> montar(Abridor abrir) {
        try {
            String indice = new String(ler(abrir, INDICE), StandardCharsets.UTF_8);
            CertificateFactory fabrica = CertificateFactory.getInstance("X.509");
            Set<X509Certificate> raizes = new HashSet<>();
            for (String linha : indice.lines().map(String::strip).toList()) {
                if (linha.isEmpty() || linha.startsWith("#")) {
                    continue;
                }
                String[] p = linha.split("\\s+");
                if (p.length != 2) {
                    throw new IllegalStateException("linha inválida em indice.txt");
                }
                byte[] bytes = ler(abrir, p[0]);
                String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                if (!hash.equalsIgnoreCase(p[1])) {
                    throw new IllegalStateException("sha256 divergente do indice.txt: " + p[0]);
                }
                raizes.add((X509Certificate) fabrica.generateCertificate(new ByteArrayInputStream(bytes)));
            }
            if (raizes.isEmpty()) {
                throw new IllegalStateException("indice.txt sem entradas");
            }
            return raizes;
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IllegalStateException("truststore ICP-Brasil inválido");
        }
    }

    private static byte[] ler(Abridor abrir, String nome) {
        try (InputStream in = abrir.apply(nome)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("arquivo do truststore ilegível: " + nome);
        }
    }
}
