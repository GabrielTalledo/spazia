package pe.edu.pucp.tesis.spazia.integration.internal.sensorthings;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import pe.edu.pucp.tesis.spazia.devices.PublicNodeDirectory.PublicNode;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicClient;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicReadModel;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicReadModel.SpaceCard;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsMapper.Flow;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsQuery.Kind;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsQuery.Options;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsQuery.Rejected;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Estado de una petición a la fachada SensorThings (SPEC-030 §2.1): cliente, ámbito visible, consulta validada y una caché por
 * petición del catálogo, las fichas y las variables de cada espacio, para que una página con {@code $expand} no repita una consulta
 * por entidad. Da forma a entidades y colecciones ({@code $select}, {@code $expand} de un nivel, paginación y {@code @iot.nextLink}).
 */
final class SensorThingsRequest {

    private final PublicClient client;
    private final HttpServletRequest req;
    private final String rest;
    private final PublicReadModel reads;
    private final PublicSpaceQuery spaceQuery;
    private final SpaceDirectory spaces;
    private final SensorThingsMapper mapper;
    private final Map<Kind, Options> options = new EnumMap<>(Kind.class);
    private final Map<UUID, Optional<SpaceCard>> cards = new HashMap<>();
    private final Map<UUID, Map<String, EnabledVariable>> enabled = new HashMap<>();
    /** Nulo cuando el Thing es el espacio; en la variante por nodos, los nodos de los espacios visibles. */
    private final Function<List<UUID>, List<PublicNode>> nodeSource;
    private List<PublicNode> nodes;
    private List<UUID> visible;
    private Map<String, String> catalog;

    SensorThingsRequest(PublicClient client, HttpServletRequest req, String rest, PublicReadModel reads, PublicSpaceQuery spaceQuery,
                        SpaceDirectory spaces, SensorThingsMapper mapper, Function<List<UUID>, List<PublicNode>> nodeSource) {
        this.nodeSource = nodeSource;
        this.client = client;
        this.req = req;
        this.rest = rest;
        this.reads = reads;
        this.spaceQuery = spaceQuery;
        this.spaces = spaces;
        this.mapper = mapper;
    }

    /** Traductor con los enlaces de la variante pedida. */
    SensorThingsMapper mapper() {
        return mapper;
    }

    List<UUID> visible() {
        if (visible == null) {
            visible = spaceQuery.publicDataSpaces(client.spaceIds());
        }
        return visible;
    }

    Map<String, String> catalog() {
        if (catalog == null) {
            catalog = new LinkedHashMap<>();
            spaceQuery.variableCatalog().forEach(v -> catalog.put(v.code(), v.unit()));
        }
        return catalog;
    }

    Map<String, EnabledVariable> enabled(UUID space) {
        return enabled.computeIfAbsent(space, spaces::enabledVariables);
    }

    private Optional<SpaceCard> card(UUID space) {
        return cards.computeIfAbsent(space, reads::space);
    }

    UUID space(String id) {
        try {
            UUID space = UUID.fromString(id);
            if (id.length() == 36 && visible().contains(space)) {
                return space;
            }
        } catch (IllegalArgumentException e) {
            // Un id que no es UUID no existe: 404 como uno ajeno.
        }
        return SensorThingsQuery.missing();
    }

    String variable(String code) {
        return catalog().containsKey(code) ? code : SensorThingsQuery.missing();
    }

    /** Variables habilitadas del espacio, sin la de aforo del catálogo, más el aforo, que siempre se publica (como la API). */
    List<String> streams(UUID space) {
        List<String> codes = new ArrayList<>(enabled(space).keySet().stream()
                .filter(c -> !SensorThingsMapper.OCCUPANCY.equals(c)).toList());
        codes.add(SensorThingsMapper.OCCUPANCY);
        Collections.sort(codes);
        return codes;
    }

    Flow flow(String id) {
        int sep = id.indexOf('~');
        if (sep < 0) {
            return SensorThingsQuery.missing();
        }
        UUID space = space(id.substring(0, sep));
        String code = id.substring(sep + 1);
        return streams(space).contains(code) ? new Flow(space, code) : SensorThingsQuery.missing();
    }

    List<Map<String, Object>> things() {
        return nodeSource == null ? visible().stream().map(this::thing).toList()
                : nodes().stream().map(this::nodeThing).toList();
    }

    /** Thing pedido por su identificador: el espacio o, en la variante por nodos, un nodo de un espacio visible. */
    Map<String, Object> thingById(String id) {
        if (nodeSource == null) {
            return thing(space(id));
        }
        return nodes().stream().filter(n -> n.publicId().equals(id)).findFirst().map(this::nodeThing)
                .orElseGet(SensorThingsQuery::missing);
    }

    private Map<String, Object> thing(UUID space) {
        return mapper.thing(space, card(space).orElseThrow(() -> new Rejected(404, null)));
    }

    private Map<String, Object> nodeThing(PublicNode node) {
        return mapper.nodeThing(node, card(node.spaceId()).orElseThrow(() -> new Rejected(404, null)));
    }

    private List<PublicNode> nodes() {
        if (nodes == null) {
            nodes = nodeSource.apply(visible());
        }
        return nodes;
    }

    /** Nodo de referencia de un flujo: el primero de su espacio, si tiene alguno. */
    private Optional<PublicNode> referenceNode(UUID space) {
        return nodes().stream().filter(n -> n.spaceId().equals(space)).findFirst();
    }

    Map<String, Object> location(UUID space) {
        return mapper.location(space, card(space).orElseThrow(() -> new Rejected(404, null)));
    }

    Map<String, Object> datastream(Flow ds) {
        String name = card(ds.space()).map(SpaceCard::name).orElse("");
        Map<String, Object> m = mapper.datastream(ds, name, catalog().getOrDefault(ds.code(), ""));
        if (nodeSource != null) {
            referenceNode(ds.space()).ifPresentOrElse(
                    n -> m.put("Thing@iot.navigationLink", mapper.link("Things", n.publicId())),
                    () -> m.remove("Thing@iot.navigationLink"));
        }
        return m;
    }

    List<Map<String, Object>> datastreams(UUID space) {
        return streams(space).stream().map(code -> datastream(new Flow(space, code))).toList();
    }

    /** Opciones de una colección (una sola validación por petición). */
    Options options(Kind kind) {
        return options.computeIfAbsent(kind, k -> SensorThingsQuery.parse(req, k, true));
    }

    Map<String, Object> entity(Kind kind, Map<String, Object> m) {
        return shape(kind, m, SensorThingsQuery.parse(req, kind, false));
    }

    Map<String, Object> collection(Kind kind, List<Map<String, Object>> all) {
        Options o = options(kind);
        int from = (int) Math.min(all.size(), (long) o.skip());
        int to = (int) Math.min(all.size(), (long) from + o.top());
        Map<String, Object> body = new LinkedHashMap<>();
        if (o.count()) {
            body.put("@iot.count", all.size());
        }
        if (to < all.size()) {
            body.put("@iot.nextLink", next(to, o.top()));
        }
        body.put("value", all.subList(from, to).stream().map(m -> shape(kind, m, o)).toList());
        return body;
    }

    /** Expande un nivel y recorta a {@code $select}; las claves internas ({@code _}) nunca salen. */
    private Map<String, Object> shape(Kind kind, Map<String, Object> m, Options o) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : m.entrySet()) {
            String key = e.getKey();
            if (key.startsWith("_")) {
                continue;
            }
            String nav = key.endsWith("@iot.navigationLink") ? key.substring(0, key.indexOf('@')) : key;
            if (o.select().isEmpty() || o.select().contains(nav)) {
                out.put(key, e.getValue());
            }
        }
        for (String x : o.expand()) {
            out.put(x, expanded(kind, x, m));
        }
        return out;
    }

    private Object expanded(Kind kind, String nav, Map<String, Object> m) {
        return switch (kind) {
            case THING -> {
                UUID space = (UUID) m.get("_space");
                yield "Locations".equals(nav) ? List.of(strip(location(space)))
                        : datastreams(space).stream().map(SensorThingsRequest::strip).toList();
            }
            case DATASTREAM -> {
                Flow ds = (Flow) m.get("_datastream");
                yield switch (nav) {
                    case "Thing" -> nodeSource == null ? strip(thing(ds.space()))
                            : referenceNode(ds.space()).map(n -> strip(nodeThing(n))).orElse(null);
                    case "Sensor" -> strip(mapper.sensor(ds.code()));
                    default -> strip(mapper.observedProperty(ds.code()));
                };
            }
            case OBSERVATION -> strip(datastream((Flow) m.get("_datastream")));
            default -> SensorThingsQuery.missing();
        };
    }

    private static Map<String, Object> strip(Map<String, Object> m) {
        Map<String, Object> out = new LinkedHashMap<>(m);
        out.keySet().removeIf(k -> k.startsWith("_"));
        return out;
    }

    /** Enlace absoluto a la página siguiente: conserva las opciones de la consulta y avanza {@code $skip}. */
    private String next(int skip, int top) {
        StringBuilder q = new StringBuilder(mapper.root()).append(rest).append('?');
        for (String p : SensorThingsQuery.CARRIED) {
            Optional.ofNullable(req.getParameter(p)).ifPresent(v -> q.append(p).append('=').append(encode(v)).append('&'));
        }
        return q.append("$skip=").append(skip).append("&$top=").append(top).toString();
    }

    private static String encode(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
