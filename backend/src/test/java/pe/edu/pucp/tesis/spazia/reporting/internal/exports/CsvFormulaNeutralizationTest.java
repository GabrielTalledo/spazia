package pe.edu.pucp.tesis.spazia.reporting.internal.exports;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SR-07, SPEC-020 R11: un texto que una hoja de cálculo evaluaría como fórmula sale neutralizado; un número negativo no cambia. */
class CsvFormulaNeutralizationTest {

    private static final ExportWriter.Table TABLE = new ExportWriter.Table("Reservas", List.of("title", "delta"),
            List.<Object[]>of(new Object[] {"=HYPERLINK(\"x\")", -5}, new Object[] {"@cmd", null}, new Object[] {"+51 999", 2}));

    @TempDir
    Path dir;

    @Test
    @DisplayName("R11: en CSV la celda =HYPERLINK(\"x\") lleva apóstrofo y -5 sigue siendo número")
    void csvCellsAreNeutralized() {
        String[] lines = new String(ExportWriter.csv(TABLE), StandardCharsets.UTF_8).split("\r\n");
        assertThat(lines[1]).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\",-5");
        assertThat(lines[2]).isEqualTo("'@cmd,");
        assertThat(lines[3]).isEqualTo("'+51 999,2");
    }

    @Test
    @DisplayName("R11: en Excel el texto es de tipo cadena, con apóstrofo, y no hay fórmulas")
    void xlsxTextCellsAreStrings() throws IOException {
        Path file = Files.write(dir.resolve("tabla.xlsx"), ExportWriter.xlsx(TABLE));
        Map<String, String> parts = new HashMap<>();
        // Se lee por el directorio central: el libro se escribe en flujo y las cabeceras locales no traen el tamaño.
        try (ZipFile zip = new ZipFile(file.toFile())) {
            for (ZipEntry e : Collections.list(zip.entries())) {
                parts.put(e.getName(), new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        String sheet = parts.get("xl/worksheets/sheet1.xml");
        assertThat(sheet).doesNotContain("<f>").containsPattern("<c r=\"A2\"[^>]*t=\"(s|inlineStr)\"");
        assertThat(String.join("", parts.values())).containsPattern("(&apos;|&#39;|')=HYPERLINK");
    }
}
