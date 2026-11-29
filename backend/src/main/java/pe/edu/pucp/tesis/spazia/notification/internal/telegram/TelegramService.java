package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.notification.api.TelegramChannel;

/**
 * Canal Telegram (FE-37, D-17, SD-15): disponible solo con el interruptor encendido y el bot configurado; sin vínculo no envía
 * (SPEC-026 R16).
 */
@Component
class TelegramService implements TelegramChannel {

    private final TelegramBotApi bot;
    private final TelegramLinkStore store;
    private final FeatureSwitches switches;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration codeTtl;

    TelegramService(TelegramBotApi bot, TelegramLinkStore store, FeatureSwitches switches, TransactionTemplate tx, Clock clock,
                    @Value("${spazia.telegram.link-code-ttl:10m}") Duration codeTtl) {
        this.bot = bot;
        this.store = store;
        this.switches = switches;
        this.tx = tx;
        this.clock = clock;
        this.codeTtl = codeTtl;
    }

    @Override
    public boolean available() {
        return switches.isEnabled(FeatureSwitch.TELEGRAM) && bot.configured();
    }

    @Override
    public LinkCode issueLinkCode(UUID appUserId) {
        String code = LinkCodes.create();
        Instant now = clock.instant();
        tx.executeWithoutResult(s -> store.replaceCode(appUserId, LinkCodes.hash(code), now, now.plus(codeTtl)));
        return new LinkCode(code, codeTtl.toSeconds());
    }

    @Override
    public SendResult send(UUID appUserId, String text) {
        if (!available()) {
            return SendResult.DISABLED;
        }
        Optional<Long> chat = store.chatOf(appUserId);
        if (chat.isEmpty()) {
            return SendResult.NOT_LINKED;
        }
        return bot.send(chat.get(), text) ? SendResult.SENT : SendResult.FAILED;
    }
}
