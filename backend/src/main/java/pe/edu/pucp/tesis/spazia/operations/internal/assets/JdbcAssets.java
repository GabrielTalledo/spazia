package pe.edu.pucp.tesis.spazia.operations.internal.assets;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.operations.api.Assets;

/** Puerto {@link Assets} sobre la tabla {@code asset}: siempre filtrado por espacio (INV-05; SPEC-030 §2.2). */
@Component
class JdbcAssets implements Assets {

    private final AssetStore store;

    JdbcAssets(AssetStore store) {
        this.store = store;
    }

    @Override
    public List<AssetView> listActive(UUID spaceId) {
        return store.active(spaceId).stream().map(r -> new AssetView(r.assetId(), r.spaceId(), r.name(), r.kind(), r.status())).toList();
    }

    @Override
    public Optional<AssetRef> find(UUID spaceId, UUID assetId) {
        return store.find(spaceId, assetId).map(r -> new AssetRef(r.assetId(), r.spaceId(), r.name(), r.status()));
    }

    @Override
    public boolean usable(UUID spaceId, UUID assetId) {
        return find(spaceId, assetId).filter(a -> !"retired".equals(a.status())).isPresent();
    }
}
