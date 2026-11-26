package pe.edu.pucp.tesis.spazia.space.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** FE-105 (D-22, ADR-0013, CP-21): subida en dos pasos, validación del objeto, EXIF fuera y variantes listas. */
@SpringBootTest
@AutoConfigureMockMvc
class PhotoFlowTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PhotoStorage storage;

    @Autowired
    PhotoProcessor processor;

    private final JsonMapper json = JsonMapper.builder().build();

    private MockHttpServletResponse send(MockHttpServletRequestBuilder req, String body) throws Exception {
        MockHttpServletRequestBuilder r = req.with(user("persona").roles("admin")).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t");
        if (body != null) {
            r = r.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(r).andReturn().getResponse();
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Foto', :slug, 'court', 20, '{}'::jsonb, '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        return id;
    }

    /** JPEG de 400 x 200 con un segmento EXIF que declara orientación 6 (girar 90 grados) y un marcador de ubicación. */
    private static byte[] jpegWithExif() throws Exception {
        BufferedImage img = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", plain);
        byte[] jpg = plain.toByteArray();
        byte[] tiff = {'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0};
        byte[] gps = "GPS-LAT-12.0".getBytes(StandardCharsets.US_ASCII);
        int len = 2 + 6 + tiff.length + gps.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpg, 0, 2);
        out.write(new byte[] {(byte) 0xff, (byte) 0xe1, (byte) (len >> 8), (byte) len, 'E', 'x', 'i', 'f', 0, 0});
        out.write(tiff);
        out.write(gps);
        out.write(jpg, 2, jpg.length - 2);
        return out.toByteArray();
    }

    @Test
    @DisplayName("CP-21: la foto sube en dos pasos, sale sin EXIF con miniatura y medio, y la galería la sirve con URL firmada")
    void twoStepUploadStripsExif() throws Exception {
        UUID space = space();
        byte[] original = jpegWithExif();
        MockHttpServletResponse created = send(post("/api/v1/spaces/{s}/photo-uploads", space),
                "{\"content_type\":\"image/jpeg\",\"size_bytes\":%d,\"alt_text\":\"Vista de la losa\"}".formatted(original.length));
        assertThat(created.getStatus()).isEqualTo(201);
        JsonNode upload = json.readTree(created.getContentAsString());
        UUID photo = UUID.fromString(upload.get("space_photo_id").asString());

        // Sin el archivo en el almacén la confirmación es 409.
        assertThat(send(post("/api/v1/spaces/{s}/photos/{p}/confirm", space, photo), null).getStatus()).isEqualTo(409);

        storage.write("incoming/" + space + "/" + photo, original);
        MockHttpServletResponse confirmed = send(post("/api/v1/spaces/{s}/photos/{p}/confirm", space, photo), null);
        assertThat(confirmed.getStatus()).isEqualTo(202);
        assertThat(json.readTree(confirmed.getContentAsString()).get("status").asString()).isEqualTo("processing");

        processor.process(photo);
        JsonNode list = json.readTree(send(get("/api/v1/spaces/{s}/photos", space), null).getContentAsString());
        assertThat(list.get(0).get("status").asString()).isEqualTo("ready");
        assertThat(list.get(0).get("thumb_url").asString()).contains("signature=");
        assertThat(list.get(0).get("url_expires_at").isNull()).isFalse();

        byte[] medium = storage.read("photos/" + space + "/" + photo + "/medium.jpg");
        assertThat(new String(medium, StandardCharsets.ISO_8859_1)).doesNotContain("Exif").doesNotContain("GPS-LAT");
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(medium));
        assertThat(out.getWidth()).isEqualTo(200);
        assertThat(out.getHeight()).isEqualTo(400);
        assertThat(storage.size("incoming/" + space + "/" + photo)).isEmpty();
    }

    @Test
    @DisplayName("ADR-0013: un objeto cuya firma no es la del tipo declarado es 422 y un tipo no admitido se rechaza al pedir la subida")
    void wrongSignatureIsRejected() throws Exception {
        UUID space = space();
        assertThat(send(post("/api/v1/spaces/{s}/photo-uploads", space),
                "{\"content_type\":\"image/gif\",\"size_bytes\":10,\"alt_text\":\"x\"}").getStatus()).isEqualTo(422);
        byte[] notJpeg = "esto no es una imagen".getBytes(StandardCharsets.UTF_8);
        JsonNode upload = json.readTree(send(post("/api/v1/spaces/{s}/photo-uploads", space),
                "{\"content_type\":\"image/jpeg\",\"size_bytes\":%d,\"alt_text\":\"x\"}".formatted(notJpeg.length))
                .getContentAsString());
        UUID photo = UUID.fromString(upload.get("space_photo_id").asString());
        storage.write("incoming/" + space + "/" + photo, notJpeg);
        assertThat(send(post("/api/v1/spaces/{s}/photos/{p}/confirm", space, photo), null).getStatus()).isEqualTo(422);
        assertThat(jdbc.sql("SELECT count(*) FROM space_photo WHERE space_photo_id = ?").param(photo).query(Long.class).single()).isZero();
    }
}
