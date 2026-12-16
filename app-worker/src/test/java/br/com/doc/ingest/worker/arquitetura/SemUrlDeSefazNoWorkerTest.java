package br.com.doc.ingest.worker.arquitetura;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Irmão do {@code SemUrlDeSefazNoCodigoTest} do adapter (inv. 14, DA-7): o executável também não embute
 * endpoint do AN, nem no Java nem nos recursos (application.yml). A URL só entra por variável de ambiente.
 */
class SemUrlDeSefazNoWorkerTest {

    private static final List<String> PROIBIDOS = List.of("fazenda.gov.br", ".asmx", "?wsdl");

    @Test
    void nenhumaUrlDeSefazNoMainDoWorker() throws IOException {
        List<String> achados = new ArrayList<>();
        for (Path raiz : List.of(Path.of("src/main/java"), Path.of("src/main/resources"))) {
            assertThat(raiz).isDirectory();
            try (Stream<Path> arquivos = Files.walk(raiz)) {
                for (Path arquivo : arquivos.filter(Files::isRegularFile).toList()) {
                    String conteudo = Files.readString(arquivo);
                    for (String proibido : PROIBIDOS) {
                        if (conteudo.contains(proibido)) {
                            achados.add(arquivo + " contém " + proibido);
                        }
                    }
                }
            }
        }
        assertThat(achados).isEmpty();
    }
}
