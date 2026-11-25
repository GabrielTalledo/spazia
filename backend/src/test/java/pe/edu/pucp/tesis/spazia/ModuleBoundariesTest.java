package pe.edu.pucp.tesis.spazia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import pe.edu.pucp.tesis.violationfixture.FixtureApplication;

/**
 * CP-03 (D-02, RNF-22): las fronteras entre los 16 módulos se verifican en cada build. La segunda
 * prueba usa una aplicación mínima aparte donde booking toca un interno de identity.
 */
class ModuleBoundariesTest {

  @Test
  void sixteenModulesRespectTheirBoundaries() {
    ApplicationModules modules = ApplicationModules.of(SpaziaApplication.class);
    assertThat(modules.stream().count()).isEqualTo(16);
    modules.verify();
  }

  @Test
  void bookingUsingIdentityInternalsFailsVerification() {
    ApplicationModules modules = ApplicationModules.of(FixtureApplication.class, new ImportOption.OnlyIncludeTests());
    assertThatThrownBy(modules::verify)
        .hasMessageContaining("booking")
        .hasMessageContaining("identity");
  }
}
