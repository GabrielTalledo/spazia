package pe.edu.pucp.tesis.spazia.shared.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import tools.jackson.databind.json.JsonMapper;

/** Orden de entrega por conexión (INV-05, D-08) y caché de autorización del flujo en vivo, sin base ni contexto de Spring. */
class LiveHubUnitTest {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    private static LiveHub hub(SpaceAccessPolicy policy) {
        return new LiveHub(new LiveProperties(0, 45, 1000, 3600), mock(JdbcClient.class), provider(policy),
                provider((LiveStateSource) null), JsonMapper.builder().build());
    }

    private static UsernamePasswordAuthenticationToken auth(UUID user, String role) {
        return new UsernamePasswordAuthenticationToken(new Actor(user, role), null);
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }

    @Test
    @DisplayName("Las tareas de una misma conexión corren de una en una y en el orden en que se encolaron, con un ejecutor de muchas hebras")
    void tasksOfOneConnectionKeepEmissionOrder() throws Exception {
        LiveConnection c = new LiveConnection(new SseEmitter(0L), auth(UUID.randomUUID(), "user"), null);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Integer> seen = Collections.synchronizedList(new ArrayList<>());
            AtomicInteger concurrent = new AtomicInteger();
            AtomicInteger overlaps = new AtomicInteger();
            int total = 2000;
            CountDownLatch done = new CountDownLatch(total);
            for (int i = 0; i < total; i++) {
                int n = i;
                c.enqueue(pool, () -> {
                    if (concurrent.incrementAndGet() > 1) {
                        overlaps.incrementAndGet();
                    }
                    seen.add(n);
                    concurrent.decrementAndGet();
                    done.countDown();
                });
            }
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(overlaps.get()).isZero();
            assertThat(seen).hasSize(total).isSorted();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("Una tarea que falla no frena las siguientes de la conexión")
    void failingTaskDoesNotStopTheQueue() throws Exception {
        LiveConnection c = new LiveConnection(new SseEmitter(0L), auth(UUID.randomUUID(), "user"), null);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch next = new CountDownLatch(1);
            c.enqueue(pool, () -> {
                throw new IllegalStateException("falla de prueba");
            });
            c.enqueue(pool, next::countDown);
            assertThat(next.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("INV-05: la decisión de acceso se reutiliza (TTL corto), se renueva con closeSpace y un permiso retirado cierra la conexión")
    void authorizationDecisionIsCachedAndInvalidated() throws Exception {
        SpaceAccessPolicy policy = mock(SpaceAccessPolicy.class);
        AtomicReference<SpaceAccessPolicy.Decision> answer = new AtomicReference<>(SpaceAccessPolicy.Decision.ALLOWED);
        AtomicInteger calls = new AtomicInteger();
        when(policy.check(any(), eq(Set.of("user", "operator", "admin")))).thenAnswer(i -> {
            calls.incrementAndGet();
            return answer.get();
        });
        LiveHub hub = hub(policy);
        try {
            UUID space = UUID.randomUUID();
            hub.open(auth(UUID.randomUUID(), "operator"), null, null);
            for (int i = 0; i < 5; i++) {
                hub.onCommand(space, "{}");
            }
            waitUntil(() -> calls.get() >= 1);
            Thread.sleep(300);
            assertThat(calls.get()).as("cinco eventos, una sola consulta de autorización").isEqualTo(1);

            hub.closeSpace(space);
            assertThat(calls.get()).as("closeSpace descarta la decisión y la vuelve a evaluar").isEqualTo(2);
            hub.onCommand(space, "{}");
            Thread.sleep(300);
            assertThat(calls.get()).isEqualTo(2);

            answer.set(SpaceAccessPolicy.Decision.FORBIDDEN);
            hub.closeSpace(space);
            assertThat(calls.get()).isEqualTo(3);
            hub.onCommand(space, "{}");
            Thread.sleep(300);
            assertThat(calls.get()).as("la conexión sin permiso ya se cerró").isEqualTo(3);
        } finally {
            hub.destroy();
        }
    }

    @Test
    @DisplayName("closeUser descarta las decisiones del usuario: una conexión nueva del mismo usuario vuelve a consultar")
    void closeUserDropsCachedDecisions() throws Exception {
        SpaceAccessPolicy policy = mock(SpaceAccessPolicy.class);
        AtomicInteger calls = new AtomicInteger();
        when(policy.check(any(), any())).thenAnswer(i -> {
            calls.incrementAndGet();
            return SpaceAccessPolicy.Decision.ALLOWED;
        });
        LiveHub hub = hub(policy);
        try {
            UUID space = UUID.randomUUID();
            UUID user = UUID.randomUUID();
            hub.open(auth(user, "operator"), null, null);
            hub.onCommand(space, "{}");
            waitUntil(() -> calls.get() >= 1);
            hub.closeUser(user);
            hub.open(auth(user, "operator"), null, null);
            hub.onCommand(space, "{}");
            waitUntil(() -> calls.get() >= 2);
            assertThat(calls.get()).isEqualTo(2);
        } finally {
            hub.destroy();
        }
    }
}
