package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.verify.FigureVerifier;

/**
 * Memoria de la conversación (FE-74, CAMBIO-008): las últimas N interacciones completas van como mensajes y las anteriores, en un
 * resumen determinista sin llamar al modelo. Las interacciones sin respuesta o rechazadas no vuelven al modelo.
 */
final class ChatMemory {

    private static final int SUMMARY_MAX = 1200;
    private static final int QUESTION_MAX = 80;
    private static final int ANSWER_MAX = 100;

    private record Interaction(String question, String answer) {
    }

    private final List<Interaction> all = new ArrayList<>();
    private final int fullTurns;

    ChatMemory(List<Map<String, Object>> history, int fullTurns, Set<String> refusals) {
        this.fullTurns = Math.max(0, fullTurns);
        String question = null;
        for (Map<String, Object> message : history) {
            String content = (String) message.get("content");
            if ("user".equals(message.get("role"))) {
                question = content;
            } else if (question != null) {
                if (!refusals.contains(content)) {
                    all.add(new Interaction(question, content));
                }
                question = null;
            }
        }
    }

    private int firstFull() {
        return Math.max(0, all.size() - fullTurns);
    }

    List<ModelPort.ModelMessage> messages() {
        List<ModelPort.ModelMessage> out = new ArrayList<>();
        for (Interaction i : all.subList(firstFull(), all.size())) {
            out.add(new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.USER,
                    List.of(new ModelPort.Text(FreeText.question(i.question())))));
            out.add(new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.ASSISTANT,
                    List.of(new ModelPort.Text(FreeText.mask(i.answer())))));
        }
        return out;
    }

    /** Resumen de lo que ya no va completo; vacío si no hace falta. Conserva lo más reciente si no cabe. */
    String summary() {
        StringBuilder out = new StringBuilder();
        for (Interaction i : all.subList(0, firstFull())) {
            out.append("• ").append(clip(i.question(), QUESTION_MAX)).append(" → ").append(clip(i.answer(), ANSWER_MAX)).append('\n');
        }
        String s = out.toString().strip();
        return s.length() > SUMMARY_MAX ? s.substring(s.length() - SUMMARY_MAX) : s;
    }

    String previousQuestion() {
        return all.isEmpty() ? null : all.getLast().question();
    }

    /** Las cifras de respuestas anteriores ya pasaron la verificación: se pueden volver a citar. */
    void admitVerifiedFigures(FigureVerifier verifier) {
        all.forEach(i -> verifier.admitPrior(i.answer(), i.question()));
    }

    private static String clip(String text, int max) {
        String flat = FreeText.mask(FreeText.neutralize(text)).replaceAll("\\s+", " ").strip();
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }
}
