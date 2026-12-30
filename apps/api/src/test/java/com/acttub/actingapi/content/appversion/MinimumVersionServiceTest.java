package com.acttub.actingapi.content.appversion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MinimumVersionServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    private static final Duration SETTLE = Duration.ofHours(6);

    private final Map<StorePlatform, AppVersion> live = new EnumMap<>(StorePlatform.class);
    private final MinimumVersionStore store = mock(MinimumVersionStore.class);
    private final Map<StorePlatform, MinimumVersionState> rows = new EnumMap<>(StorePlatform.class);
    private final List<String> notices = new ArrayList<>();
    private final Set<StorePlatform> configured = EnumSet.allOf(StorePlatform.class);
    private final List<String> reported = new ArrayList<>();
    private final FailureReporter failures = new FailureReporter() {
        @Override
        public void report(Throwable failure, FailureKind kind, FailureContext context) {
            reported.add(kind + " " + context.location());
        }
    };
    private Instant now = T0;

    @BeforeEach
    void rememberChecksBetweenRuns() {
        when(store.load()).thenAnswer(call -> new EnumMap<>(rows));
        doAnswer(call -> {
            StorePlatform platform = call.getArgument(0);
            var old = rows.getOrDefault(platform, MinimumVersionState.empty(platform));
            put(platform, old.minimum(), call.getArgument(1), call.getArgument(2));
            return null;
        }).when(store).observe(any(), any(), any());
        when(store.raise(any(), any(), any(), any())).thenAnswer(call -> {
            StorePlatform platform = call.getArgument(0);
            var old = rows.getOrDefault(platform, MinimumVersionState.empty(platform));
            if (!Objects.equals(old.minimum(), call.getArgument(1))) return false;
            put(platform, call.getArgument(2), old.storeVersion(), old.liveSince());
            return true;
        });
    }

    private void put(StorePlatform platform, AppVersion minimum, AppVersion storeVersion, Instant since) {
        rows.put(platform, new MinimumVersionState(platform, minimum, storeVersion, since));
    }

    private MinimumVersionService service() {
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now;
            }
        };
        StoreVersions stores = new StoreVersions() {
            @Override
            public Optional<AppVersion> live(StorePlatform platform) {
                return Optional.ofNullable(live.get(platform));
            }

            @Override
            public boolean configured(StorePlatform platform) {
                return configured.contains(platform);
            }
        };
        return new MinimumVersionService(stores, store,
                (platform, from, to, storeVersion) -> notices.add(platform.key() + " " + from + "->" + to + " store=" + storeVersion),
                failures, SETTLE, clock);
    }

    private static AppVersion v(String text) {
        return AppVersion.parse(text).orElseThrow();
    }

    @Test
    void 새_마이너_판은_처음_본_뒤_정한_시간이_지나야_그_플랫폼만_올린다() {
        MinimumVersionService service = service();
        put(StorePlatform.IOS, v("1.1.0"), v("1.1.3"), T0.minus(Duration.ofDays(3)));
        put(StorePlatform.ANDROID, v("1.1.0"), v("1.1.3"), T0.minus(Duration.ofDays(3)));
        live.put(StorePlatform.IOS, v("1.2.0"));
        live.put(StorePlatform.ANDROID, v("1.1.3"));

        assertThat(service.check()).isZero();
        assertThat(rows.get(StorePlatform.IOS).storeVersion()).isEqualTo(v("1.2.0"));
        assertThat(rows.get(StorePlatform.IOS).liveSince()).isEqualTo(T0);
        assertThat(service.ios()).isEqualTo("1.1.0");

        now = T0.plus(SETTLE).minusSeconds(1);
        assertThat(service.check()).isZero();

        now = T0.plus(SETTLE);
        assertThat(service.check()).isEqualTo(1);
        assertThat(service.ios()).isEqualTo("1.2.0");
        assertThat(service.android()).isEqualTo("1.1.0");
        assertThat(notices).containsExactly("ios 1.1.0->1.2.0 store=1.2.0");
    }

    @Test
    void 패치만_나가면_올리지_않고_기다린_시간도_다시_센다() {
        MinimumVersionService service = service();
        put(StorePlatform.ANDROID, v("1.2.0"), v("1.2.0"), T0.minus(Duration.ofDays(3)));
        live.put(StorePlatform.ANDROID, v("1.2.1"));

        now = T0.plus(Duration.ofDays(2));
        assertThat(service.check()).isZero();
        assertThat(rows.get(StorePlatform.ANDROID).storeVersion()).isEqualTo(v("1.2.1"));
        assertThat(rows.get(StorePlatform.ANDROID).liveSince()).isEqualTo(now);
        assertThat(service.android()).isEqualTo("1.2.0");
        assertThat(notices).isEmpty();
    }

    @Test
    void 하루_넘게_못_읽은_스토어는_한_번만_알리고_다시_읽으면_새로_센다() {
        MinimumVersionService service = service();
        live.put(StorePlatform.IOS, v("1.2.0"));
        service.check();
        now = T0.plus(Duration.ofDays(1));
        service.check();
        assertThat(reported).isEmpty();

        now = now.plusSeconds(1);
        service.check();
        now = now.plus(Duration.ofDays(3));
        service.check();
        assertThat(reported).containsExactly("EXTERNAL MinimumVersionService.check.android");

        live.put(StorePlatform.ANDROID, v("1.2.0"));
        service.check();
        live.remove(StorePlatform.ANDROID);
        now = now.plus(Duration.ofHours(23));
        service.check();
        assertThat(reported).hasSize(1);
        now = now.plus(Duration.ofHours(2));
        service.check();
        assertThat(reported).hasSize(2);
    }

    @Test
    void 키를_주지_않은_스토어는_못_읽어도_알리지_않는다() {
        configured.remove(StorePlatform.ANDROID);
        live.put(StorePlatform.IOS, v("1.2.0"));
        MinimumVersionService service = service();
        service.check();
        now = T0.plus(Duration.ofDays(5));
        service.check();
        assertThat(reported).isEmpty();
    }

    @Test
    void 스토어_판을_모르면_아무것도_바꾸지_않는다() {
        MinimumVersionService service = service();
        put(StorePlatform.IOS, v("1.1.0"), v("1.1.3"), T0.minus(Duration.ofDays(3)));

        now = T0.plus(Duration.ofDays(30));
        assertThat(service.check()).isZero();
        assertThat(rows.get(StorePlatform.IOS)).isEqualTo(
                new MinimumVersionState(StorePlatform.IOS, v("1.1.0"), v("1.1.3"), T0.minus(Duration.ofDays(3))));
        assertThat(rows.get(StorePlatform.ANDROID)).isNull();
        assertThat(service.ios()).isEqualTo("1.1.0");
        assertThat(service.android()).isEmpty();
    }

    @Test
    void 처음_켜면_지금_스토어_판의_x_y_0까지만_올린다() {
        MinimumVersionService service = service();
        live.put(StorePlatform.IOS, v("1.1.2"));

        assertThat(service.check()).isZero();
        now = T0.plus(SETTLE);
        assertThat(service.check()).isEqualTo(1);
        assertThat(service.ios()).isEqualTo("1.1.0");
        assertThat(notices).containsExactly("ios null->1.1.0 store=1.1.2");
    }

    @Test
    void 다른_서버가_먼저_올렸으면_알리지_않는다() {
        MinimumVersionService service = service();
        put(StorePlatform.IOS, v("1.1.0"), v("1.2.0"), T0);
        live.put(StorePlatform.IOS, v("1.2.0"));
        doReturn(false).when(store).raise(any(), any(), any(), any());

        now = T0.plus(SETTLE);
        assertThat(service.check()).isZero();
        verify(store).raise(StorePlatform.IOS, v("1.1.0"), v("1.2.0"), now);
        assertThat(notices).isEmpty();
    }
}
