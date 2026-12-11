package br.com.doc.ingest.cli;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** A CLI é Java puro (DA-96): sem Spring, sem adapters e sem outros apps. */
@AnalyzeClasses(packages = "br.com.doc.ingest", importOptions = ImportOption.DoNotIncludeTests.class)
class ArquiteturaCliTest {

    @ArchTest
    static final ArchRule semAdapterNemApp = noClasses()
            .that().resideInAPackage("br.com.doc.ingest.cli..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "br.com.doc.ingest.adapter..", "br.com.doc.ingest.worker..", "br.com.doc.ingest.api..")
            .because("a CLI só compõe domínio, infra e cofre (DA-96)");

    @ArchTest
    static final ArchRule semSpring = noClasses()
            .that().resideInAPackage("br.com.doc.ingest.cli..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "picocli..")
            .because("sem framework nem lib de CLI (DA-96)");
}
