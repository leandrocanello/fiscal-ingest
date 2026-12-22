package br.com.doc.ingest.adapter.nfse;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Regras do adapter do ADN: só domínio, JDK, Jackson e SLF4J; nunca o adapter da NF-e (CLAUDE.md §19, DA-122). */
@AnalyzeClasses(packages = "br.com.doc.ingest.adapter.nfse", importOptions = ImportOption.DoNotIncludeTests.class)
class ArquiteturaAdnTest {

    private static final String ADN = "br.com.doc.ingest.adapter.nfse..";

    @ArchTest
    static final ArchRule soDependeDoDominioJdkJacksonESlf4j = classes()
            .that().resideInAPackage(ADN)
            .should().onlyDependOnClassesThat().resideInAnyPackage(
                    ADN, "br.com.doc.ingest.domain..", "java..", "javax..",
                    "com.fasterxml.jackson..", "org.slf4j..", "")
            .because("um adapter depende só do domínio e das suas bibliotecas (CLAUDE.md §19; DA-122, DA-123)");

    @ArchTest
    static final ArchRule naoDependeDoAdapterDaNfe = noClasses()
            .that().resideInAPackage(ADN)
            .should().dependOnClassesThat().resideInAnyPackage("br.com.doc.ingest.adapter.nfe..")
            .because("um adapter não depende de outro (CLAUDE.md §19; DA-122: cópia, não dependência)");

    @ArchTest
    static final ArchRule semSpring = noClasses()
            .that().resideInAPackage(ADN)
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..")
            .because("Spring só nos app-* (ADR-027)");
}
