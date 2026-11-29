package pe.edu.pucp.tesis.spazia.space.internal.templates;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.space.api.SpaceTemplates;

/** Puerto {@link SpaceTemplates} sobre {@code space_template} (SPEC-030 §2.2): lo usa el alta de espacios para copiar el perfil. */
@Component
class JdbcSpaceTemplates implements SpaceTemplates {

    private final TemplateStore store;

    JdbcSpaceTemplates(TemplateStore store) {
        this.store = store;
    }

    @Override
    public List<TemplateView> listActive() {
        return store.list("active").stream().map(JdbcSpaceTemplates::view).toList();
    }

    @Override
    public Optional<TemplateView> find(UUID templateId) {
        return store.find(templateId).map(JdbcSpaceTemplates::view);
    }

    private static TemplateView view(TemplateStore.Row r) {
        return new TemplateView(r.templateId(), r.name(), r.templateKind(), r.version(), r.system(), r.status(), r.profile());
    }
}
