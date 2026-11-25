package pe.edu.pucp.tesis.spazia.space;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** SPEC-006 R6: slug opaco de 10 caracteres base32, sin colisión en 1000 y sin relación con el nombre ni el id. */
class SlugGeneratorTest {

    @Test
    void generates1000DistinctOpaqueSlugs() {
        SlugGenerator generator = new SlugGenerator();
        String name = "cancha";
        UUID id = UUID.randomUUID();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String slug = generator.next();
            assertThat(slug).matches("^[a-z2-7]{10}$");
            assertThat(id.toString().replace("-", "")).doesNotContain(slug);
            assertThat(slug).doesNotContain(name);
            seen.add(slug);
        }
        assertThat(seen).hasSize(1000);
    }
}
