package br.com.doc.ingest.worker.arquitetura;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleName;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * O worker só conhece portas do domínio (CLAUDE.md §19, inv. 3 e 4, DA-32). A composição com Spring,
 * adapters e infra fica só em {@code worker.config} e em {@code AplicacaoWorker} (ADR-027, E4-S07).
 */
@AnalyzeClasses(packages = "br.com.doc.ingest", importOptions = ImportOption.DoNotIncludeTests.class)
class ArquiteturaWorkerTest {

    private static final String COMPOSICAO = "br.com.doc.ingest.worker.config..";

    @ArchTest
    static final ArchRule processadorNaoDependeDeAdapterNemDeInfra = noClasses()
            .that().resideInAPackage("br.com.doc.ingest.worker..")
            .and().resideOutsideOfPackage(COMPOSICAO)
            .and(not(simpleName("AplicacaoWorker")))
            .should().dependOnClassesThat().resideInAnyPackage(
                    "br.com.doc.ingest.adapter..", "br.com.doc.ingest.infra..", "br.com.doc.ingest.certvault..",
                    "org.springframework..", "jakarta.xml..", "javax.xml..", "org.w3c..", "java.sql..")
            .because("coleta, processador e push falam só com portas: XML e cStat ficam no adapter, SQL na "
                    + "infra, Spring na composição (DA-32, ADR-027)");

    @ArchTest
    static final ArchRule aplicacaoNaRaizDoWorker = classes()
            .that().haveSimpleName("AplicacaoWorker")
            .should().resideInAPackage("br.com.doc.ingest.worker")
            .because("o @SpringBootApplication varre a partir da raiz do worker");
}
