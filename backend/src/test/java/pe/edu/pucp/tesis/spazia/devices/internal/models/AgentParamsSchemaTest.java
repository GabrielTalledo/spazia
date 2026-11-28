package pe.edu.pucp.tesis.spazia.devices.internal.models;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** ADR-0024: la huella del esquema de parámetros coincide con la que calcula el nodo. */
class AgentParamsSchemaTest {

    @Test
    @DisplayName("El esquema del agente produce la misma huella que el nodo")
    void sameHashAsNode() {
        String schema = """
                {"$schema":"https://json-schema.org/draft/2020-12/schema","title":"Parámetros del conteo admitidos por el agente",
                 "type":"object","properties":{"enabled":{"type":"boolean"},
                 "every_s":{"type":"integer","minimum":5,"maximum":900},"input_size":{"enum":[320,416,640]},
                 "light_min_lux_proxy":{"type":"number","minimum":0,"maximum":255},
                 "max_detections":{"type":"integer","minimum":1,"maximum":300},"min_box_px":{"type":"integer","minimum":4,"maximum":200},
                 "min_confidence":{"type":"number","minimum":0.05,"maximum":0.95},"model":{"type":"string"},
                 "nms_iou":{"type":"number","minimum":0.1,"maximum":0.9},"smoothing_window":{"type":"integer","minimum":1,"maximum":10},
                 "snapshot":{"type":"object","properties":{"blur_sigma":{"type":"number","minimum":2,"maximum":20},
                 "box_padding_px":{"type":"integer","minimum":0,"maximum":32},"jpeg_quality":{"type":"integer","minimum":30,"maximum":85}}},
                 "zones_version":{"type":"integer","minimum":1}}}
                """;
        assertThat(AgentParamsSchema.of(JsonMapper.shared().readTree(schema)).sha256())
                .isEqualTo("4571758ef38c61ad3c3d232ae979a7face41194580db429a0195f40481534e05");
    }
}
