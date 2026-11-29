package pe.edu.pucp.tesis.spazia.assistant.internal.narration;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.assistant.internal.budget.AiBudget;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelGateway;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.Insights;
import pe.edu.pucp.tesis.spazia.reporting.Narration;
import pe.edu.pucp.tesis.spazia.reporting.NarrationRequest;
import pe.edu.pucp.tesis.spazia.reporting.ReportNarrator;

/**
 * Narración de reportes y partes diarios (FE-115, DLT-019, SPEC-020 §2.2): interruptor, caché por contenido, reserva de
 * presupuesto, una sola llamada al modelo sin herramientas, marcado de cifras contra los hechos y liquidación del costo. La caché
 * va antes de la reserva para que un acierto no cobre; un fallo del proveedor libera la reserva (INV-09, INV-15).
 */
@Service
class NarrationService implements ReportNarrator {

    private static final int MAX_PARAGRAPHS = 8;
    private static final int MAX_PARAGRAPH_CHARS = 1200;
    private static final String BLOCKED_REASON = "unverified_figure";

    /** Lo que cambia entre las dos narraciones. */
    private record Profile(String feature, AiBudget.Feature budget, FeatureSwitch featureSwitch, String promptVersion, String prompt) {
    }

    private final NarrationLedger ledger;
    private final ModelGateway gateway;
    private final AiBudget budget;
    private final FeatureSwitches switches;
    private final Clock clock;
    private final MeterRegistry meters;
    private final String modelKey;
    private final int maxOutputTokens;
    private final int reportMaxOutputTokens;
    private final boolean cachePrefix;
    private final double[] prices;
    private final Profile report = profile(AiBudget.Feature.REPORT_SUMMARY, FeatureSwitch.AI_REPORT_SUMMARY, "narration-report.v2");
    private final Profile daily = profile(AiBudget.Feature.DAILY_OPS, FeatureSwitch.AI_DAILY_OPS, "narration-daily.v1");

    NarrationService(NarrationLedger ledger, ModelGateway gateway, AiBudget budget, FeatureSwitches switches, Clock clock,
                     MeterRegistry meters,
                     @Value("${spazia.assistant.narration.model-key:${spazia.assistant.provider:none}}") String modelKey,
                     @Value("${spazia.assistant.narration.max-output-tokens:700}") int maxOutputTokens,
                     @Value("${spazia.assistant.narration.report-max-output-tokens:1500}") int reportMaxOutputTokens,
                     @Value("${spazia.assistant.prompt-cache:true}") boolean cachePrefix,
                     @Value("${spazia.assistant.pricing.input-per-mtok:0.10}") double input,
                     @Value("${spazia.assistant.pricing.output-per-mtok:0.50}") double output,
                     @Value("${spazia.assistant.pricing.cache-read-per-mtok:0.01}") double cacheRead,
                     @Value("${spazia.assistant.pricing.cache-write-per-mtok:0.125}") double cacheWrite) {
        this.ledger = ledger;
        this.gateway = gateway;
        this.budget = budget;
        this.switches = switches;
        this.clock = clock;
        this.meters = meters;
        this.modelKey = modelKey;
        this.maxOutputTokens = maxOutputTokens;
        this.reportMaxOutputTokens = reportMaxOutputTokens;
        this.cachePrefix = cachePrefix;
        this.prices = new double[] {input, output, cacheRead, cacheWrite};
    }

    @Override
    public Narration narrate(NarrationRequest request) {
        Profile p = request.kind() == NarrationRequest.NarrationKind.DAILY_OPS ? daily : report;
        if (!switches.isEnabled(p.featureSwitch())) {
            return status(p, Narration.Status.AI_DISABLED, null);
        }
        String key = sha256(p.feature() + "|" + modelKey + "|" + p.promptVersion() + "|" + request.contentHash());
        if (!request.force()) {
            Optional<NarrationLedger.Cached> hit = ledger.lookup(key);
            if (hit.isPresent()) {
                ledger.cacheHit(request, p.feature(), p.promptVersion(), hit.get().model());
                meters.counter("spazia_ai_response_cache_hits_total", "feature", p.feature()).increment();
                return new Narration(Narration.Status.OK, hit.get().paragraphs(), unverified(hit.get().paragraphs()),
                        hit.get().model(), p.promptVersion(), true, BigDecimal.ZERO, null, hit.get().insights());
            }
        }
        if (!gateway.configured()) {
            return status(p, Narration.Status.AI_DISABLED, null);
        }
        if (!gateway.available()) {
            return status(p, Narration.Status.AI_UNAVAILABLE, null);
        }
        return generate(p, key, request);
    }

    private Narration generate(Profile p, String key, NarrationRequest request) {
        String role = ledger.role(request.requestedBy());
        AiBudget.Reservation reservation;
        try {
            // En tareas sin usuario no hay cuota personal (solo aplica al chat): cuentan los topes del espacio y de la plataforma.
            AiBudget.Role charged = role == null ? AiBudget.Role.ADMIN : AiBudget.Role.valueOf(role.toUpperCase(Locale.ROOT));
            reservation = budget.reserve(new AiBudget.ReserveRequest(p.budget(), request.requestedBy(), charged, request.spaceId(), null));
        } catch (AiBudget.BudgetDenied denied) {
            return status(p, Narration.Status.BUDGET_EXHAUSTED, denied.code());
        }
        ledger.system(reservation.questionId());
        NarrationLedger.Entry entry = new NarrationLedger.Entry(reservation.questionId(), p.feature(), p.promptVersion(), role,
                clock.instant());
        ModelPort.ModelResponse response;
        try {
            response = gateway.complete(new ModelPort.ModelRequest(p.prompt(), List.of(),
                    List.of(new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.USER, List.of(new ModelPort.Text(message(request))))),
                    p == report ? reportMaxOutputTokens : maxOutputTokens, cachePrefix));
        } catch (ModelPort.ModelUnavailable e) {
            ledger.call(entry, request, null, modelKey, BigDecimal.ZERO, "provider_unavailable", 0);
            budget.release(reservation.questionId(), BigDecimal.ZERO, true);
            return status(p, Narration.Status.AI_UNAVAILABLE, null);
        }
        BigDecimal cost = cost(response.usage());
        String model = response.model() == null ? modelKey : response.model();
        meters.counter("spazia_ai_cost_usd_total", "feature", p.feature()).increment(cost.doubleValue());
        String text = text(response);
        Optional<InsightParser.Parsed> parsed = response.stopReason() == ModelPort.StopReason.REFUSAL || text.isBlank()
                ? Optional.empty()
                : p == report ? InsightParser.parse(text, request.facts())
                        : Optional.of(new InsightParser.Parsed(text, Insights.NONE));
        if (parsed.isEmpty()) {
            ledger.call(entry, request, response, model, cost, "empty_output", 0);
            budget.release(reservation.questionId(), cost, false);
            return status(p, Narration.Status.AI_UNAVAILABLE, null);
        }
        Insights insights = parsed.get().insights();
        List<Narration.Paragraph> paragraphs = paragraphs(parsed.get().prose(), request.facts());
        int unverified = unverified(paragraphs);
        ledger.call(entry, request, response, model, cost, null, unverified);
        if (unverified > 0) {
            ledger.blocked(entry, request, BLOCKED_REASON);
            meters.counter("spazia_ai_blocks_total", "layer", "output").increment();
        }
        // También se guarda la bloqueada: pedirla de nuevo no cobra y solo «regenerar» vuelve al modelo (R6).
        ledger.store(key, p.feature(), p.promptVersion(), model, paragraphs, insights);
        budget.confirm(reservation.questionId(), cost);
        return new Narration(Narration.Status.OK, paragraphs, unverified, model, p.promptVersion(), false, cost, null, insights);
    }

    private static Narration status(Profile p, Narration.Status status, String denial) {
        return new Narration(status, List.of(), 0, null, p.promptVersion(), false, BigDecimal.ZERO, denial);
    }

    private static int unverified(List<Narration.Paragraph> paragraphs) {
        return (int) paragraphs.stream().flatMap(p -> p.figures().stream()).filter(f -> !f.verified()).count();
    }

    /** Hechos entre marcas para que el modelo los trate como datos; el texto libre va delimitado y truncado (X-23). */
    static String message(NarrationRequest r) {
        StringBuilder sb = new StringBuilder("Periodo: ").append(r.periodFrom()).append(" a ").append(r.periodTo()).append("\n<hechos>\n");
        for (Fact f : r.facts()) {
            sb.append('[').append(f.factId()).append("] ").append(plain(f.label())).append(": ");
            if (f.value() != null) {
                sb.append(f.value().stripTrailingZeros().toPlainString());
                if (f.unit() != null) {
                    sb.append(' ').append(f.unit());
                }
            } else {
                sb.append(f.text() == null ? "sin dato" : FreeText.wrap(plain(f.text())));
            }
            sb.append('\n');
        }
        return sb.append("</hechos>").toString();
    }

    private static String plain(String s) {
        return s.replace("<hechos>", "").replace("</hechos>", "").replace('\n', ' ');
    }

    /** Párrafos dentro de los límites del contrato: uno largo se parte por oraciones y se omiten los que pasen de ocho. */
    private static List<Narration.Paragraph> paragraphs(String text, List<Fact> facts) {
        List<Narration.Paragraph> out = new ArrayList<>();
        for (String raw : text.strip().split("\\n\\s*\\n")) {
            String rest = raw.strip().replaceAll("\\s*\\n\\s*", " ");
            while (!rest.isEmpty() && out.size() < MAX_PARAGRAPHS) {
                int cut = rest.length();
                if (cut > MAX_PARAGRAPH_CHARS) {
                    int sentence = rest.lastIndexOf(". ", MAX_PARAGRAPH_CHARS - 1);
                    int space = rest.lastIndexOf(' ', MAX_PARAGRAPH_CHARS);
                    cut = sentence > 0 ? sentence + 1 : space > 0 ? space : MAX_PARAGRAPH_CHARS;
                }
                String paragraph = rest.substring(0, cut).strip();
                out.add(new Narration.Paragraph(paragraph, FigureChecker.check(paragraph, facts)));
                rest = rest.substring(cut).strip();
            }
        }
        return out;
    }

    private static String text(ModelPort.ModelResponse response) {
        StringBuilder sb = new StringBuilder();
        for (ModelPort.ContentBlock b : response.content()) {
            if (b instanceof ModelPort.Text t) {
                sb.append(t.text());
            }
        }
        return sb.toString();
    }

    private BigDecimal cost(ModelPort.Usage u) {
        return BigDecimal.valueOf((u.inputTokens() * prices[0] + u.outputTokens() * prices[1] + u.cacheReadTokens() * prices[2]
                + u.cacheWriteTokens() * prices[3]) / 1_000_000d).setScale(6, RoundingMode.UP);
    }

    private static Profile profile(AiBudget.Feature feature, FeatureSwitch featureSwitch, String version) {
        try {
            String prompt = new ClassPathResource("assistant/prompts/" + version + ".md").getContentAsString(StandardCharsets.UTF_8);
            return new Profile(feature.name().toLowerCase(Locale.ROOT), feature, featureSwitch, version, prompt);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
