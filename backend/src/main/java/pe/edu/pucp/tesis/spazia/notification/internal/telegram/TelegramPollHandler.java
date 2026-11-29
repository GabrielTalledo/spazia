package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.notification.api.TelegramChannel;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Sondeo programado {@code telegram_poll} (FE-37, D-16, SPEC-026 R14): un {@code /start <código>} vigente vincula el chat privado
 * al operador, consume el código y confirma sin datos personales. También limpia los vínculos de cuentas suprimidas.
 */
@Component
class TelegramPollHandler implements ScheduledTaskHandler {

    static final String CONFIRMATION = "Tu chat quedó vinculado a Spazia. Aquí recibirás las alertas de tus espacios.";

    private final TelegramBotApi bot;
    private final TelegramChannel channel;
    private final TelegramLinkStore store;
    private final TransactionTemplate tx;
    private final ObjectProvider<MeterRegistry> meters;
    private final Clock clock;

    TelegramPollHandler(TelegramBotApi bot, TelegramChannel channel, TelegramLinkStore store, TransactionTemplate tx,
                        ObjectProvider<MeterRegistry> meters, Clock clock) {
        this.bot = bot;
        this.channel = channel;
        this.store = store;
        this.tx = tx;
        this.meters = meters;
        this.clock = clock;
    }

    @Override
    public TaskType type() {
        return TaskType.TELEGRAM_POLL;
    }

    @Override
    public void run(TaskContext context) {
        store.dropErased();
        if (!channel.available()) {
            count("disabled");
            return;
        }
        try {
            bot.updates(store.nextOffset()).forEach(this::handle);
            count("ok");
        } catch (TelegramBotApi.Failure e) {
            count("failed");
            throw e;
        }
    }

    /** El vínculo y el avance del cursor se confirman juntos; el mensaje al chat sale después. */
    private void handle(TelegramBotApi.Update update) {
        Instant now = clock.instant();
        boolean linked = tx.execute(s -> {
            store.saveOffset(update.id(), now);
            if (update.chatId() == null) {
                return false;
            }
            Optional<String> code = LinkCodes.fromMessage(update.text());
            return code.flatMap(c -> store.consume(LinkCodes.hash(c), now)).filter(store::activeOperator).map(user -> {
                store.link(user, update.chatId(), now);
                return true;
            }).orElse(false);
        });
        if (linked) {
            bot.send(update.chatId(), CONFIRMATION);
        }
    }

    private void count(String result) {
        MeterRegistry registry = meters.getIfAvailable();
        if (registry != null) {
            registry.counter("notification.telegram.poll", "result", result).increment();
        }
    }
}
