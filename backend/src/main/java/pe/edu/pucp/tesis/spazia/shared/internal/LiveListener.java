package pe.edu.pucp.tesis.spazia.shared.internal;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Oyente de {@code spazia_live} con conexión JDBC propia, fuera del pool (03 D-02 L250, DLT-008): una hebra recibe con espera, entrega
 * los avisos de estado al {@link LiveHub} y, si pasan 45 s sin ningún aviso (ni el latido), reconecta y pide {@code resync} (D-08 L982).
 */
@Component
class LiveListener implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(LiveListener.class);
    private static final String CHANNEL = "spazia_live";

    private final DataSourceProperties datasource;
    private final LiveProperties props;
    private final LiveHub hub;
    private final JsonMapper mapper;
    private volatile boolean running;
    private volatile Thread thread;

    LiveListener(DataSourceProperties datasource, LiveProperties props, LiveHub hub, JsonMapper mapper) {
        this.datasource = datasource;
        this.props = props;
        this.hub = hub;
        this.mapper = mapper;
    }

    @Override
    public void start() {
        running = true;
        Thread t = Thread.ofPlatform().name("spazia-live-listener").daemon(true).unstarted(this::run);
        thread = t;
        t.start();
    }

    @Override
    public void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running && thread != null;
    }

    private void run() {
        boolean reconnect = false;
        while (running) {
            try (Connection c = DriverManager.getConnection(datasource.determineUrl(), datasource.determineUsername(),
                    datasource.determinePassword())) {
                try (Statement st = c.createStatement()) {
                    st.execute("LISTEN " + CHANNEL);
                }
                if (reconnect) {
                    hub.resync();
                }
                reconnect = true;
                listen(c.unwrap(PGConnection.class));
            } catch (SQLException | RuntimeException e) {
                if (running) {
                    LOG.warn("Se perdió el oyente de {}; se reintenta", CHANNEL, e);
                    pause();
                }
            }
        }
    }

    private void listen(PGConnection pg) throws SQLException {
        long lastSeen = System.nanoTime();
        long staleNanos = props.staleSeconds() * 1_000_000_000L;
        while (running) {
            PGNotification[] received = pg.getNotifications(500);
            if (received != null && received.length > 0) {
                lastSeen = System.nanoTime();
                for (PGNotification n : received) {
                    dispatch(n.getParameter());
                }
            } else if (System.nanoTime() - lastSeen > staleNanos) {
                return;
            }
        }
    }

    private void dispatch(String payload) {
        try {
            JsonNode json = mapper.readTree(payload);
            String kind = json.path("kind").asString("");
            if ("state".equals(kind)) {
                String trace = json.path("traceparent").asString("");
                hub.onStateChanged(UUID.fromString(json.path("space_id").asString()), json.path("version").asLong(),
                        trace.isBlank() ? null : trace);
            } else if ("alert".equals(kind)) {
                hub.onAlert(UUID.fromString(json.path("space_id").asString()), json.path("data").toString());
            } else if ("command".equals(kind)) {
                hub.onCommand(UUID.fromString(json.path("space_id").asString()), json.path("data").toString());
            }
        } catch (RuntimeException e) {
            LOG.warn("Aviso ilegible en {}: se ignora", CHANNEL, e);
        }
    }

    private void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
