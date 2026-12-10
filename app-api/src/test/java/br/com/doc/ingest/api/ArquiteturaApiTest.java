package br.com.doc.ingest.api;

import br.com.doc.ingest.api.ingestao.IngestaoController;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.Recebimentos;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** Spring só no app-api (ADR-027); o controller de ingestão só fala com o caso de uso. */
class ArquiteturaApiTest {

    private static final JavaClasses PRODUCAO = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("br.com.doc.ingest");

    @Test
    void dominioIngestPushEInfraNaoUsamSpring() {
        noClasses()
                .that().resideInAnyPackage("br.com.doc.ingest.domain..", "br.com.doc.ingest.push..",
                        "br.com.doc.ingest.infra..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework..")
                .check(PRODUCAO);
    }

    @Test
    void controllerDeIngestaoSoFalaComOCasoDeUso() {
        noClasses()
                .that().belongToAnyOf(IngestaoController.class)
                .should().dependOnClassesThat().belongToAnyOf(Recebimentos.class, BlobStore.class,
                        AutenticadorIngestao.class)
                .orShould().dependOnClassesThat().resideInAnyPackage("br.com.doc.ingest.infra..",
                        "br.com.doc.ingest.adapter..")
                .check(PRODUCAO);
    }
}
