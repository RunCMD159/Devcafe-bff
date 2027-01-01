package de.devcafe.tokenhandler.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The library must not know the applications that use it (REQ-046). */
class LibraryBoundaryTest {

  private static final String LIBRARY = "de.devcafe.tokenhandler.";

  @Test
  @DisplayName("REQ-046: The library depends neither on the BFF, another own module nor on the gateway")
  void independentOfBffAndRouting() {
    var library = new ClassFileImporter()
        .withImportOption(new ImportOption.DoNotIncludeTests())
        .importPackages("de.devcafe.tokenhandler");
    // Otherwise an empty import would make the rule pass.
    assertThat(library.stream().map(JavaClass::getName))
        .contains(LIBRARY + "SessionStore", LIBRARY + "login.TokenRefresh");

    noClasses()
        .should().dependOnClassesThat(describe("belong to another module of this project or to Spring Cloud",
            (JavaClass c) -> c.getName().startsWith("de.devcafe.") && !c.getName().startsWith(LIBRARY)
                || c.getName().startsWith("org.springframework.cloud.")))
        .check(library);
  }
}
