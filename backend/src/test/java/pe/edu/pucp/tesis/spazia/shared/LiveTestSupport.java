package pe.edu.pucp.tesis.spazia.shared;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Apoyo de las pruebas del flujo en vivo: sesiones sembradas en la base y un cliente SSE mínimo con sello de llegada. */
final class LiveTestSupport {

    private LiveTestSupport() {
    }

    record Session(UUID userId, String token) {
    }

    record Event(String name, String id, String data, long nanos) {
    }

    static Session session(JdbcClient jdbc, String role, UUID... assigned) throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', :role, 'active')
                """).param("u", user).param("email", user + "@example.org").param("role", role).update();
        for (UUID space : assigned) {
            jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(user).param(space).update();
        }
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', false, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return new Session(user, token);
    }

    /** Conexión SSE abierta con MockMvc: sondea el cuerpo, separa los eventos y guarda su hora de llegada. */
    static final class SseClient implements AutoCloseable {

        final List<Event> events = new CopyOnWriteArrayList<>();
        final MvcResult result;
        volatile boolean ended;
        volatile Long retry;
        private int consumed;
        private volatile boolean stopped;

        SseClient(MockMvc mvc, String token, String lastEventId) throws Exception {
            var req = get("/api/v1/stream").cookie(new Cookie("__Host-session", token)).accept("text/event-stream");
            if (lastEventId != null) {
                req = req.header("Last-Event-ID", lastEventId);
            }
            result = mvc.perform(req).andReturn();
            start("sse-test-reader", this::poll);
            start("sse-test-waiter", () -> {
                try {
                    result.getAsyncResult(300_000);
                } catch (RuntimeException e) {
                    // plazo agotado o cierre con error: el flujo ya no está
                }
                ended = true;
            });
        }

        private static void start(String name, Runnable body) {
            Thread t = new Thread(body, name);
            t.setDaemon(true);
            t.start();
        }

        String header(String name) {
            return result.getResponse().getHeader(name);
        }

        private void poll() {
            while (!stopped) {
                try {
                    String all = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
                    int end;
                    while ((end = all.indexOf("\n\n", consumed)) >= 0) {
                        parse(all.substring(consumed, end));
                        consumed = end + 2;
                    }
                    Thread.sleep(2);
                } catch (InterruptedException e) {
                    return;
                } catch (RuntimeException | java.io.UnsupportedEncodingException e) {
                    // lectura concurrente con la escritura: se reintenta
                }
            }
        }

        private void parse(String block) {
            String name = null;
            String id = null;
            StringBuilder data = new StringBuilder();
            for (String line : block.split("\n")) {
                if (line.startsWith("event:")) {
                    name = line.substring(6).trim();
                } else if (line.startsWith("id:")) {
                    id = line.substring(3).trim();
                } else if (line.startsWith("data:")) {
                    data.append(line.substring(5).trim());
                } else if (line.startsWith("retry:")) {
                    retry = Long.parseLong(line.substring(6).trim());
                }
            }
            if (name != null) {
                events.add(new Event(name, id, data.toString(), System.nanoTime()));
            }
        }

        /** Primer evento que cumple el predicado dentro del plazo, o nulo. */
        Event await(Predicate<Event> match, long millis) throws InterruptedException {
            long deadline = System.nanoTime() + millis * 1_000_000L;
            do {
                for (Event e : events) {
                    if (match.test(e)) {
                        return e;
                    }
                }
                Thread.sleep(2);
            } while (System.nanoTime() < deadline);
            return null;
        }

        @Override
        public void close() {
            stopped = true;
        }
    }
}
