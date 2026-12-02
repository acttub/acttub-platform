package com.acttub.actingapi.feature.appversion.adapter.db;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

import com.acttub.actingapi.feature.appversion.app.MinimumVersionStore;
import com.acttub.actingapi.feature.appversion.domain.AppVersion;
import com.acttub.actingapi.feature.appversion.domain.MinimumVersionState;
import com.acttub.actingapi.feature.appversion.domain.StorePlatform;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 플랫폼별 자동 최소 판의 Postgres 구현 — {@code app_min_versions}(V105). 문장은 {@link AppMinVersionJpaRepository} 에 있다. */
@Repository
@ConditionalOnProperty(name = "MIN_VERSION_AUTO_RAISE", havingValue = "true")
class PostgresMinimumVersionStore implements MinimumVersionStore {

    private final AppMinVersionJpaRepository versions;
    private final TransactionTemplate transaction;

    PostgresMinimumVersionStore(AppMinVersionJpaRepository versions, PlatformTransactionManager transactionManager) {
        this.versions = versions;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public Map<StorePlatform, MinimumVersionState> load() {
        Map<StorePlatform, MinimumVersionState> states = new EnumMap<>(StorePlatform.class);
        for (AppMinVersionJpaRepository.Row row : versions.rows()) {
            StorePlatform.fromKey(row.getPlatform()).ifPresent(platform -> states.put(platform, new MinimumVersionState(
                    platform, version(row.getMinimum()), version(row.getStoreVersion()), row.getStoreLiveSince())));
        }
        return states;
    }

    @Override
    public void observe(StorePlatform platform, AppVersion storeVersion, Instant now) {
        transaction.executeWithoutResult(status -> {
            if (versions.insertSeen(platform.key(), storeVersion.toString(), now) == 0) {
                versions.updateSeen(platform.key(), storeVersion.toString(), now);
            }
        });
    }

    @Override
    public boolean raise(StorePlatform platform, AppVersion from, AppVersion to, Instant now) {
        Integer changed = transaction.execute(status -> from == null
                ? versions.raiseFromNone(platform.key(), to.toString(), now)
                : versions.raiseFrom(platform.key(), from.toString(), to.toString(), now));
        return changed != null && changed == 1;
    }

    private static AppVersion version(String text) {
        return text == null ? null : AppVersion.parse(text).orElse(null);
    }
}
