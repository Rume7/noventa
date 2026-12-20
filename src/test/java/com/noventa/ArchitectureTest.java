package com.noventa;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** ADR 0001: dependencies point inward, and the core stays free of frameworks. */
@AnalyzeClasses(packages = "com.noventa", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {
  @ArchTest
  static final ArchRule layers =
      layeredArchitecture()
          .consideringOnlyDependenciesInLayers()
          .layer("Domain")
          .definedBy("com.noventa.domain..")
          .layer("Application")
          .definedBy("com.noventa.application..")
          .layer("Web")
          .definedBy("com.noventa.adapter.web..")
          .layer("Persistence")
          .definedBy("com.noventa.adapter.persistence..")
          .layer("Config")
          .definedBy("com.noventa.config..")
          .whereLayer("Config")
          .mayNotBeAccessedByAnyLayer()
          .whereLayer("Web")
          .mayNotBeAccessedByAnyLayer()
          .whereLayer("Persistence")
          .mayOnlyBeAccessedByLayers("Config")
          .whereLayer("Application")
          .mayOnlyBeAccessedByLayers("Web", "Persistence", "Config")
          .whereLayer("Domain")
          .mayOnlyBeAccessedByLayers("Application", "Web", "Persistence", "Config");

  @ArchTest
  static final ArchRule coreIsFrameworkFree =
      noClasses()
          .that()
          .resideInAnyPackage("com.noventa.domain..", "com.noventa.application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "org.springframework..",
              "jakarta..",
              "io.swagger..",
              "org.springdoc..",
              "com.fasterxml.jackson..",
              "tools.jackson..",
              "io.micrometer..",
              "java.sql..",
              "javax.sql..");
}
