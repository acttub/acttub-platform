package com.acttub.actingapi.reading.reading.app;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.reading.reading.app.CloudVoiceRepository.CacheEntry;
import com.acttub.actingapi.reading.reading.app.VoiceEngine.Purpose;
import com.acttub.actingapi.reading.reading.app.VoiceEngine.Voiced;
import com.acttub.actingapi.platform.observability.LlmCall;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.Hashing;

public final class CloudVoiceService {
    public static final int EXPIRES_IN_SECONDS = 600;
    /** 한 요청의 한도. 화면의 한 줄(한 배역의 연속 대사)이 길 수 있어 엔진이 나눠 만든다(SOMA-792). */
    public static final int MAX_CHARS = 5_000;
    /**
     * 서버가 한꺼번에 만드는 글자 수. 만든 소리는 저장할 때까지 메모리에 있고 크기가 글 길이에 비례하므로 글자 수로 센다. 한 사람은 가장 긴
     * 줄 하나({@link #MAX_CHARS})만큼까지다.
     */
    static final int SERVER_CHARS = 20_000;
    /** 짧은 줄도 이만큼은 센다. */
    static final int LINE_MIN_CHARS = 250;
    private static final String CACHE_FORMAT = "wav2";
    /** 요청 하나는 받은 때부터 이 시간 안에 끝낸다(SOMA-1266). 앱 요청 제한(30초)보다 짧다. 엔진은 이 마감을 넘길 호출을 하지 않는다. */
    static final Duration REQUEST_DEADLINE = Duration.ofSeconds(25);
    /**
     * 미리 만들 줄의 무료 시도는 요청 마감에서 이만큼 앞서 끝낸다(SOMA-1266). 남은 시간에 유료 단계(200자 조각 11초)를 부른다 — 무료를
     * 끝내 얻지 못한 이 요청도, 서버가 미리 만드는 같은 줄을 기다리던 요청도.
     */
    static final Duration PAID_RESERVE = Duration.ofSeconds(13);
    /**
     * 지금 들을 줄: 회차의 지금 줄에서 상대 대사 이만큼 앞까지와 위치를 모르는 줄(SOMA-1266). 유료 단계까지 쓴다. 그보다 앞선 줄은
     * 미리 만들 줄이라 무료 단계만 쓴다.
     */
    static final int NOW_AHEAD_LINES = 1;

    private final CloudVoiceRepository repository;
    private final CloudVoiceStorage storage;
    private final VoiceEngine engine;
    private final CloudVoiceSettings settings;
    private final Clock clock;
    private final VoicePlan plan;
    private final UpcomingVoiceLines upcoming;
    private final Executor background;
    private final LlmTelemetry telemetry;
    /**
     * 지금 만들고 있는 음성(캐시 열쇠 → 결과). 같은 줄을 앱과 미리 만들기가 동시에 요청해도 엔진은 한 번만 부른다(SOMA-949).
     * 서버 한 대 안에서만 막는다 — 배포 중 두 대가 겹치는 잠깐은 같은 줄을 두 번 만들 수 있다.
     */
    private final Map<String, CompletableFuture<CacheEntry>> making = new ConcurrentHashMap<>();
    /**
     * 오늘 고품질 목소리를 받은 회차(회차 → 날짜). 이미 시작한 리딩은 하루 한도를 넘어도 끝까지 같은 목소리로 읽는다(SOMA-949) —
     * 도중에 429를 받으면 앱이 남은 줄을 기기 목소리로 읽어 배역 목소리가 바뀐다. 새 회차는 한도를 그대로 지킨다. 서버를 다시
     * 띄우면 잊는다(그 뒤 첫 요청만 한도를 다시 본다). 월 한도는 이와 상관없이 지킨다.
     */
    private final Map<UUID, LocalDate> voicedSessions = new ConcurrentHashMap<>();
    private final AccountSlots slots = new AccountSlots(SERVER_CHARS, MAX_CHARS);
    /** 줄을 붙들고 기다리는 동안 쉬는 방법(SOMA-1000·1266). 시험에서만 바꾼다. */
    private Pause pause = Thread::sleep;

    /** 기다리는 동안 쉬기. {@link Thread#sleep(long)} 과 같다. */
    @FunctionalInterface
    interface Pause {
        void sleep(long millis) throws InterruptedException;
    }

    /** 시험용 — 기다리는 동안 실제로 자지 않게 한다. */
    CloudVoiceService pausingWith(Pause pause) {
        this.pause = pause;
        return this;
    }

    /**
     * @param upcoming 회차의 대사 줄과 지금 줄을 읽는다 — 요청한 줄 뒤의 상대 대사를 미리 만들어 둔다(SOMA-949)
     * @param background 미리 만들기를 돌릴 곳. {@code null} 이면 가상 스레드
     * @param telemetry 엔진을 부른 줄마다 글자 수로 계량 기록을 남길 곳(SOMA-1331)
     */
    public CloudVoiceService(CloudVoiceRepository repository, CloudVoiceStorage storage,
            VoiceEngine engine, CloudVoiceSettings settings, Clock clock, VoicePlan plan,
            UpcomingVoiceLines upcoming, Executor background, LlmTelemetry telemetry) {
        this.repository = repository; this.storage = storage; this.engine = engine;
        this.settings = settings; this.clock = clock; this.plan = plan == null ? VoicePlan.NONE : plan;
        this.upcoming = upcoming;
        this.background = background == null ? Executors.newVirtualThreadPerTaskExecutor() : background;
        this.telemetry = telemetry;
    }

    /**
     * 대본 정보(scriptId 또는 회차 sessionId)가 있으면 무료 배우의 「계정 첫 리딩」도 가려 준다(SOMA-917, 11/5부터 대본마다가 아니라 계정당 한 번 — SOMA-1060).
     * 둘 다 있으면 회차가 먼저다. 없으면(옛 앱) 예전과 똑같다.
     */
    public Status status(UUID userId, UUID scriptId, UUID sessionId) {
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        boolean pro = plan.pro(userId);
        Access access = access(userId, scriptId, sessionId, pro);
        if (access == Access.PRO_ONLY && sessionId != null) {
            // 재연습 회차의 상대 대사가 지금 목소리로 전부 만들어져 있으면 무료 배우도 연다(SOMA-1056). 새로 만들지 않으니
            // 하루 한도를 쓰지 않는다 — 앱은 남은 한도와 회차 줄 수를 비교하므로 쓴 양을 0으로 알린다.
            int lines = replayableLines(userId, sessionId);
            if (lines > 0) {
                return new Status(true, null, repository.consent(userId), Math.max(settings.dailyLineCap(), lines), 0,
                        REPLAY, false, engine.model());
            }
        }
        return new Status(access.available(), inFreePeriod() ? settings.freeUntil() : null, repository.consent(userId),
                pro ? settings.proMonthlyLineCap() : settings.dailyLineCap(),
                pro ? repository.monthlyUsage(userId, YearMonth.from(today)) : repository.dailyUsage(userId, today),
                access.reason(), access == Access.PRO_ONLY, engine.model());
    }

    /** 글과 목소리 자리로 요청한 줄. {@code sessionId} 가 있으면 회차에서 글이 같은 줄을 찾아 자리를 안다. */
    public Result synthesize(UUID userId, String text, String preset, UUID sessionId) {
        Instant deadline = clock.instant().plus(REQUEST_DEADLINE);
        return synthesize(userId, new SessionLines.Line(text == null ? "" : text.trim(), preset), new Reading(userId, sessionId, null),
                deadline);
    }

    /**
     * 회차의 줄로 요청한 줄. 글과 목소리 자리는 서버의 대본에서 읽는다. 회차 구간에 없는 줄이나 조각은 400 이다.
     *
     * @param part 여러 말로 나눠 읽는 줄의 조각 번호(0부터). 보통 줄은 0
     */
    public Result synthesizeLine(UUID userId, UUID sessionId, UUID lineId, int part) {
        Instant deadline = clock.instant().plus(REQUEST_DEADLINE);
        Reading reading = new Reading(userId, sessionId, lineId);
        SessionLines.Line line = reading.line(part);
        if (line == null) throw invalid();
        return synthesize(userId, line, reading, deadline);
    }

    private Result synthesize(UUID userId, SessionLines.Line line, Reading reading, Instant deadline) {
        String text = line.text();
        String voice = engine.voice(line.preset());
        if (text.isEmpty() || text.length() > MAX_CHARS || voice == null) throw invalid();
        UUID sessionId = reading.sessionId;
        boolean pro = plan.pro(userId);
        Access access = access(userId, null, sessionId, pro);
        // 첫 리딩이 아닌 무료 회차는 이미 만든 줄만 준다(SOMA-1056). 새로 만들지도, 미리 만들지도 않는다.
        boolean replayOnly = access == Access.PRO_ONLY && sessionId != null;
        if (!access.available() && !replayOnly) throw unavailable();
        if (!"granted".equals(repository.consent(userId))) throw new ApiException(403, "cloud_voice_consent_required");
        String hash = hash(engine.model(), voice, text);
        CacheEntry cached = repository.findCache(hash);
        if (replayOnly) {
            if (cached == null) throw unavailable();
            return result(cached, true);
        }
        Result result = cached != null ? result(cached, true) : makeOrHold(userId, line, reading, hash, voice, pro, deadline);
        markVoiced(sessionId);
        prepareNext(userId, line, reading);
        return result;
    }

    /**
     * 한도를 넘었으면 429 다. Pro는 계정별 월 한도(SOMA-949), 일반 계정은 하루 한도다. 하루 한도는 오늘 이미 고품질 목소리로 읽기 시작한
     * 회차의 줄이면 넘지 않은 것으로 본다. 그 회차에 없는 글은 회차를 적어 보내도 센다.
     *
     * @param making 이 사람이 지금 함께 만들고 있는 다른 줄 수. 아직 사용량에 없다
     */
    private void requireWithinCap(UUID userId, SessionLines.Line line, Reading reading, boolean pro, int making) {
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        if (pro) {
            if (repository.monthlyUsage(userId, YearMonth.from(today)) + making >= settings.proMonthlyLineCap()) {
                throw new ApiException(429, "cloud_voice_monthly_limit");
            }
            return;
        }
        if (repository.dailyUsage(userId, today) + making < settings.dailyLineCap()) return;
        boolean started = reading.sessionId != null && today.equals(voicedSessions.get(reading.sessionId));
        if (!started || !reading.has(line)) throw new ApiException(429, "cloud_voice_daily_limit");
    }

    private void markVoiced(UUID sessionId) {
        if (sessionId == null) return;
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        if (voicedSessions.put(sessionId, today) == null) voicedSessions.values().removeIf(day -> !day.equals(today));
    }

    /** 요청 하나가 보는 회차. 대사 줄은 처음 필요할 때 한 번만 읽고, 그 뒤로는 지금 줄만 다시 읽는다. */
    private final class Reading {
        private final UUID userId;
        private final UUID sessionId;
        /** 줄로 요청했으면 그 줄. 글로 요청했으면 {@code null}. */
        private final UUID lineId;
        private boolean loaded;
        private SessionLines lines;
        /** 방금 {@link #lines} 와 함께 읽어 아직 쓰지 않은 지금 줄이 있다. */
        private boolean fresh;

        Reading(UUID userId, UUID sessionId, UUID lineId) {
            this.userId = userId;
            this.sessionId = sessionId;
            this.lineId = lineId;
        }

        /** 회차를 모르면 {@code null}. */
        private SessionLines lines() {
            if (!loaded && sessionId != null) {
                lines = upcoming.load(userId, sessionId);
                fresh = lines != null;
            }
            loaded = true;
            return lines;
        }

        SessionLines.Line line(int part) {
            return lines() == null ? null : lines.line(lineId, part);
        }

        private int at(SessionLines.Line line) {
            return lineId != null ? lines.indexOf(lineId) : lines.indexOf(line);
        }

        /** 이 회차에서 읽는 줄인지. 회차를 모르거나 읽지 못하면 아니다. */
        boolean has(SessionLines.Line line) {
            try {
                return lines() != null && lines.reads(line);
            } catch (RuntimeException error) {
                return false;
            }
        }

        /** 요청한 줄이 지금 줄보다 상대 대사 몇 줄 앞인지. 회차·줄을 모르거나 위치를 읽지 못하면 {@code null} — 막지 않는다. */
        Integer ahead(SessionLines.Line line) {
            try {
                if (lines() == null) return null;
                UUID current = fresh ? lines.currentLineId() : upcoming.currentLine(userId, sessionId);
                fresh = false;
                return lines.ahead(at(line), current);
            } catch (RuntimeException error) {
                return null;
            }
        }

        /** 요청한 줄 뒤로 미리 만들 상대 대사. 지금 줄에서 {@link #MAX_AHEAD_LINES}줄 안쪽만이다(SOMA-1000). */
        List<SessionLines.Line> next(SessionLines.Line line) {
            if (lines() == null) return List.of();
            List<SessionLines.Line> next = lines.after(at(line), LOOKAHEAD_LINES);
            if (next.isEmpty()) return next;
            Integer ahead = ahead(line);
            return ahead == null ? next : next.subList(0, Math.max(0, Math.min(next.size(), MAX_AHEAD_LINES - ahead)));
        }
    }

    /** 만든 음성과, 이 요청이 직접 만들었는지(아니면 다른 요청이 만든 것을 받았는지). */
    private record Made(CacheEntry entry, boolean mine) {}

    /**
     * 자리({@link AccountSlots})를 얻고 한도를 본 뒤 이 줄을 만든다. 같은 줄을 누가 이미 만들고 있으면 새로 만들지 않고 그 결과를 기다린다.
     * 자리가 없으면 지금 들을 줄은 기다리고, 미리 만들 줄은 {@link VoiceEngine.NotYet} 이다.
     */
    private Made make(UUID userId, String hash, SessionLines.Line line, String voice, Reading reading, boolean pro, Purpose purpose,
            Instant deadline) {
        String text = line.text();
        int weight = Math.max(text.length(), LINE_MIN_CHARS);
        int lines = slots.enter(userId, weight, Duration.ZERO);
        boolean waited = lines == 0;
        if (waited) {
            if (purpose == Purpose.AHEAD) throw new VoiceEngine.NotYet(null);
            lines = slots.enter(userId, weight, Duration.between(clock.instant(), deadline.minus(PAID_RESERVE)));
            if (lines == 0) throw notMade(new IllegalStateException("no voice slot opened in time"));
        }
        CompletableFuture<CacheEntry> mine = new CompletableFuture<>();
        CompletableFuture<CacheEntry> other;
        try {
            // 기다리는 동안 다른 요청이 이 줄을 만들었을 수 있다.
            CacheEntry ready = waited ? repository.findCache(hash) : null;
            if (ready != null) return new Made(ready, false);
            requireWithinCap(userId, line, reading, pro, lines - 1);
            other = making.putIfAbsent(hash, mine);
            if (other == null) return new Made(make(userId, hash, text, voice, pro, purpose, deadline, mine), true);
        } finally {
            slots.leave(userId, weight);
        }
        return new Made(await(other, deadline), false);
    }

    /**
     * 엔진이 문장을 거절하면 400, 미리 만들 줄을 지금 무료로 만들 수 없으면 {@link VoiceEngine.NotYet} 이다. 돈을 쓰지 않았으면 둘 다
     * 세지 않고, 이 줄을 기다리던 요청에도 같은 결과가 간다.
     */
    private CacheEntry make(UUID userId, String hash, String text, String voice, boolean pro, Purpose purpose, Instant deadline,
            CompletableFuture<CacheEntry> mine) {
        CacheEntry entry = new CacheEntry(hash, "reading-voice/" + hash + ".wav");
        try {
            boolean recorded;
            try {
                Instant until = purpose == Purpose.AHEAD ? deadline.minus(PAID_RESERVE) : deadline;
                Voiced voiced = synthesize(userId, text, voice, purpose, until);
                storage.upload(entry.objectKey(), voiced.wav());
                LocalDate today = LocalDate.now(clock.withZone(SEOUL));
                // Pro는 월 한도 안에서만 기록한다 — 동시에 들어온 요청이 한도를 넘기지 않게 DB가 가른다(SOMA-949).
                if (pro) recorded = repository.recordSuccessWithinMonthlyCap(userId, today, entry, engine.model(), voice,
                        voiced.stage(), voiced.wav().length, clock.instant(), settings.proMonthlyLineCap());
                else {
                    repository.recordSuccess(userId, today, entry, engine.model(), voice, voiced.stage(), voiced.wav().length,
                            clock.instant());
                    recorded = true;
                }
            } catch (VoiceEngine.NotYet notYet) {
                fail(hash, mine, notYet);
                throw notYet;
            } catch (VoiceEngine.Rejected rejected) {
                fail(hash, mine, rejected);
                throw invalid();
            } catch (RuntimeException error) {
                fail(hash, mine, error);
                throw notMade(error);
            }
            if (!recorded) {
                ApiException limit = new ApiException(429, "cloud_voice_monthly_limit");
                fail(hash, mine, limit);
                throw limit;
            }
            making.remove(hash, mine);
            mine.complete(entry);
            return entry;
        } finally {
            making.remove(hash, mine);
        }
    }

    /**
     * 엔진을 부르고 줄 하나를 계량 기록으로 남긴다(SOMA-1331). usage 는 보낸 글의 글자 수·UTF-8 바이트다. 처리방침이 이 기능의 원문
     * 기록을 적지 않아 글은 싣지 않는다. 무료 단계만 쓴 줄은 비용 0 으로 적어 Langfuse 단가가 붙지 않게 한다. 무료 단계가 지금 못
     * 만든 미리 만들기({@link VoiceEngine.NotYet})는 다시 오므로 남기지 않는다. 그 밖의 실패는 종류만 남기고 다시 던진다. 끝내지 못했어도
     * 유료로 만든 조각이 있으면({@link VoiceEngine.Spent}) 사용량에 한 줄로 적는다.
     */
    private Voiced synthesize(UUID userId, String text, String voice, Purpose purpose, Instant until) {
        Instant started = clock.instant();
        long start = System.nanoTime();
        try {
            Voiced voiced = engine.synthesize(text, voice, purpose, until);
            telemetry.record(new LlmCall(LlmStep.VOICE, null, userId, engine.model(), "", "", LlmTokens.ofText(text), started,
                    Duration.ofNanos(System.nanoTime() - start), null, Map.of("stage", voiced.stage()), null,
                    voiced.paid() ? null : 0.0));
            return voiced;
        } catch (RuntimeException thrown) {
            RuntimeException failure = thrown;
            if (thrown instanceof VoiceEngine.Spent spent) {
                failure = spent.failure();
                repository.recordSpent(userId, LocalDate.now(clock.withZone(SEOUL)));
            }
            if (failure instanceof VoiceEngine.NotYet) throw failure;
            telemetry.record(new LlmCall(LlmStep.VOICE, null, userId, engine.model(), "", "", LlmTokens.unknown(), started,
                    Duration.ofNanos(System.nanoTime() - start), failure.getClass().getSimpleName(), Map.of()));
            throw failure;
        }
    }

    /**
     * 내 만들기를 기다리던 요청에 실패를 알린다. 표에서 먼저 지운다 — 깨어난 요청이 곧바로 다시 만들러 올 때(미리 만들기가 무료 단계를
     * 못 얻은 경우) 끝난 약속을 다시 붙잡지 않게 한다.
     */
    private void fail(String hash, CompletableFuture<CacheEntry> mine, RuntimeException error) {
        making.remove(hash, mine);
        mine.completeExceptionally(error);
    }

    /** 다른 요청의 만들기를 이 요청의 마감까지 기다린다. 그쪽이 미리 만들기라 아직 못 만들었으면 {@link VoiceEngine.NotYet} 이다. */
    private CacheEntry await(CompletableFuture<CacheEntry> other, Instant deadline) {
        try {
            return other.get(Math.max(0, Duration.between(clock.instant(), deadline).toMillis()), TimeUnit.MILLISECONDS);
        } catch (ExecutionException error) {
            switch (error.getCause()) {
                case ApiException limit -> throw limit;
                case VoiceEngine.NotYet notYet -> throw notYet;
                case VoiceEngine.Rejected rejected -> throw invalid();
                default -> throw notMade(error.getCause());
            }
        } catch (TimeoutException error) {
            throw notMade(error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw notMade(error);
        }
    }

    /** 방금 요청한 줄 뒤로 미리 만들어 둘 상대 대사 수(SOMA-949). */
    static final int LOOKAHEAD_LINES = 3;

    /**
     * 지금 읽는 줄에서 상대 대사 몇 줄 앞까지 만들어 주는지(SOMA-1000). 1.1.0 앱은 리딩을 시작하면 구간 끝까지 상대 대사를
     * 쉬지 않고 요청해, 금방 나가도 수백 줄이 만들어졌다. 새 줄은 중간값 2.5초에 만들어지고 한 줄 재생은 5~6초라 이 정도면 끊기지 않는다.
     */
    static final int MAX_AHEAD_LINES = 10;
    /** 줄을 붙들고 기다리는 최대 시간(SOMA-1000·1266). 앱 요청 제한(30초)보다 짧다. */
    static final long HOLD_MILLIS = 20_000;
    static final long HOLD_POLL_MILLIS = 1_000;

    /**
     * 저장본이 없는 줄을 만든다. 다른 요청이 이 줄을 만드는 중이면 그것을 준다 — 사용량은 그쪽이 셌다.
     *
     * <p>두 경우는 1초마다 다시 보며 합쳐 {@link #HOLD_MILLIS} 까지 붙든다. 지금 읽는 줄보다 {@link #MAX_AHEAD_LINES}줄 넘게 앞선
     * 줄(SOMA-1000)은 읽는 사람이 다가올 때까지 만들지 않는다 — 1.1.0 앱은 한 줄씩 차례로 요청하므로 붙든 동안 앱의 미리 만들기도
     * 멈추고, 끝내 멀면 409 로 거절한다. 미리 만들 줄(지금 줄보다 {@link #NOW_AHEAD_LINES}줄 넘게 앞선 줄)은 무료 단계만 쓰고, 열린
     * 무료 단계가 없으면 무료 단계가 열리거나 지금 들을 줄이 될 때까지 기다린다(SOMA-1266). 마감 {@link #PAID_RESERVE} 전까지 무료를
     * 얻지 못하면 유료 단계까지 쓴다 — 409 를 받은 줄은 앱이 기기 목소리로 만들어 두고 다시 묻지 않아 그 줄만 목소리가 바뀐다.
     * 그 사이 다른 요청이 만들었으면 그것을 준다. 회차·줄을 모르거나 위치를 읽지 못하면 지금 들을 줄이다.
     */
    private Result makeOrHold(UUID userId, SessionLines.Line line, Reading reading, String hash, String voice, boolean pro,
            Instant deadline) {
        long held = 0;
        while (true) {
            CompletableFuture<CacheEntry> other = making.get(hash);
            if (other != null) {
                try {
                    return result(await(other, deadline), true);
                } catch (VoiceEngine.NotYet notYet) {
                    // 그쪽은 미리 만들기라 아직 못 만들었다 — 기다리지 않고 내 목적으로 본다.
                }
            }
            try {
                Integer ahead = reading.ahead(line);
                if (ahead == null || ahead <= MAX_AHEAD_LINES) {
                    boolean paidNow = ahead == null || ahead <= NOW_AHEAD_LINES || !clock.instant().plus(PAID_RESERVE).isBefore(deadline);
                    Purpose purpose = paidNow ? Purpose.NOW : Purpose.AHEAD;
                    Made made = make(userId, hash, line, voice, reading, pro, purpose, deadline);
                    return result(made.entry(), !made.mine());
                }
            } catch (VoiceEngine.NotYet notYet) {
                // 열린 무료 단계가 없다 — 무료 단계가 열리거나 읽는 위치가 다가올 때까지 붙든다.
            }
            // 단계를 부르느라 쓴 시간도 요청의 마감 안에 든다 — 한 번 더 쉬면 마감을 넘기는 때도 거기서 멈춘다.
            if (held >= HOLD_MILLIS || !clock.instant().plusMillis(HOLD_POLL_MILLIS).isBefore(deadline)) {
                throw new ApiException(409, "cloud_voice_too_far_ahead");
            }
            try {
                pause.sleep(HOLD_POLL_MILLIS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw notMade(error);
            }
            held += HOLD_POLL_MILLIS;
            CacheEntry cached = repository.findCache(hash);
            if (cached != null) return result(cached, true);
        }
    }

    /**
     * 회차에서 이 줄 다음에 나올 상대 대사 {@link #LOOKAHEAD_LINES}줄을 뒤에서 동시에 만들어 둔다(SOMA-949). 1.1.0 앱은 한 줄씩
     * 차례로 요청해서 상대 대사가 이어지거나 빨리 넘기면 준비가 늦었다 — 서버가 앞서 만들어 두면 다음 요청은 저장본을 바로 받는다.
     * 응답을 늦추지 않고, 실패해도 아무 영향이 없다(그 줄은 앱이 요청할 때 평소처럼 만든다). 사용 조건·하루 한도는 앱 요청과 같다.
     * 미리 만들 줄이라 무료 단계만 쓰고 기다리지 않는다 — 열린 무료 단계가 없으면 그 줄은 앱이 요청할 때 다시 본다(SOMA-1266).
     */
    private void prepareNext(UUID userId, SessionLines.Line requested, Reading reading) {
        UUID sessionId = reading.sessionId;
        if (sessionId == null) return;
        try {
            background.execute(() -> {
                try {
                    List<SessionLines.Line> next = reading.next(requested);
                    if (next.isEmpty() || !access(userId, null, sessionId, plan.pro(userId)).available()) return;
                    for (SessionLines.Line line : next) background.execute(() -> prepare(userId, reading, line));
                } catch (RuntimeException ignored) {
                    // 미리 만들기는 덤이다 — 앱 요청이 평소처럼 만든다.
                }
            });
        } catch (RuntimeException ignored) {
            // 실행기가 닫혔으면(종료 중) 미리 만들지 않는다.
        }
    }

    private void prepare(UUID userId, Reading reading, SessionLines.Line line) {
        try {
            String text = line.text();
            String voice = engine.voice(line.preset());
            if (text.length() > MAX_CHARS) return;
            String hash = hash(engine.model(), voice, text);
            if (making.containsKey(hash) || repository.findCache(hash) != null) return;
            boolean pro = plan.pro(userId);
            make(userId, hash, line, voice, reading, pro, Purpose.AHEAD, clock.instant().plus(REQUEST_DEADLINE));
        } catch (RuntimeException ignored) {
            // 한도를 넘었거나 실패하거나 지금 무료로 만들 수 없는 줄은 앱이 요청할 때 다시 만든다.
        }
    }

    /**
     * 무료 기간({@code READING_VOICE_FREE_UNTIL}) 안에는 누구나, 그 뒤에는 Pro 만 쓴다(2026-11-01부터 Pro 혜택).
     * 무료 배우도 계정에서 가장 먼저 시작한 리딩 회차 하나는 쓴다(SOMA-917) — 서버가 회차와 목소리 사용량으로 가리고 앱 값은 믿지 않는다.
     * Pro는 계정별 월 한도를 따로 적용하고, 일반 계정만 기존 서비스 전체 월 한도를 지킨다.
     */
    private Access access(UUID userId, UUID scriptId, UUID sessionId, boolean pro) {
        if (!engine.configured() || !storage.configured()) return Access.NONE;
        if (pro) return inFreePeriod() ? Access.FREE_PERIOD : Access.PRO;
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        if (repository.monthlyUsage(YearMonth.from(today)) >= settings.monthlyLineCap()) return Access.NONE;
        if (inFreePeriod()) return Access.FREE_PERIOD;
        boolean first = sessionId != null ? repository.firstReadingSession(userId, sessionId)
                : scriptId != null && repository.firstReadingScript(userId, scriptId, today);
        return first ? Access.FIRST_READING : Access.PRO_ONLY;
    }

    /** 무료 재연습으로 열 때의 이유 값(SOMA-1056). */
    static final String REPLAY = "replay";

    /** 회차 상대 대사가 지금 목소리로 전부 저장돼 있으면 그 줄 수, 아니면 0. */
    private int replayableLines(UUID userId, UUID sessionId) {
        try {
            SessionLines session = upcoming.load(userId, sessionId);
            List<SessionLines.Line> lines = session == null ? null : session.partners();
            if (lines == null || lines.isEmpty()) return 0;
            List<String> hashes = new ArrayList<>(lines.size());
            for (SessionLines.Line line : lines) hashes.add(hash(engine.model(), engine.voice(line.preset()), line.text()));
            return repository.allCached(hashes) ? lines.size() : 0;
        } catch (RuntimeException error) {
            return 0;
        }
    }

    private enum Access {
        NONE(null), FREE_PERIOD("free_period"), PRO("pro"), FIRST_READING("first_reading"), PRO_ONLY(null);
        private final String reason;
        Access(String reason) { this.reason = reason; }
        String reason() { return reason; }
        boolean available() { return reason != null; }
    }

    private boolean inFreePeriod() {
        return settings.freeUntil() != null && !clock.instant().isAfter(settings.freeUntil().toInstant());
    }

    /** 저장한 음성의 재생 주소. 주소를 만들지 못하면 이 줄만 못 준다. */
    private Result result(CacheEntry entry, boolean cached) {
        try {
            return new Result(storage.playbackUrl(entry.objectKey(), EXPIRES_IN_SECONDS), cached, EXPIRES_IN_SECONDS);
        } catch (RuntimeException error) {
            throw notMade(error);
        }
    }

    private static ApiException invalid() {
        return new ApiException(400, "invalid_voice_request");
    }

    /** 이 회차는 고품질 목소리를 쓸 수 없다. 앱은 회차가 끝날 때까지 다시 묻지 않는다. */
    private static ApiException unavailable() {
        return ApiException.external(503, "cloud_voice_unavailable", new IllegalStateException("cloud voice is unavailable"));
    }

    /** 이 줄을 이번에는 만들지 못했다. 앱은 이 줄만 기기에서 읽고 다음 줄은 다시 묻는다. */
    private static ApiException notMade(Throwable cause) {
        return ApiException.external(503, "cloud_voice_temporarily_unavailable", cause);
    }

    /**
     * 캐시 키. 끝의 {@link #CACHE_FORMAT}은 저장 파일 형식의 판이다 — 2026-10-01~02에 WAV를 두 번 싸서
     * 저장한 파일(틱·지지직)을 다시 내주지 않으려고 올렸다.
     */
    static String hash(String model, String voice, String text) {
        return Hashing.sha256Hex(model + "\n" + voice + "\n" + text + "\n" + CACHE_FORMAT);
    }

    /**
     * dailyLimit/dailyUsed는 구버전 호환 필드다. Pro에게는 한국 달력 월의 한도·사용량을 담는다.
     *
     * @param model 서버가 지금 쓰는 엔진의 모델 이름. 저장본 열쇠에 쓰는 이름과 같다({@link VoiceEngine#model()})
     */
    public record Status(boolean available, java.time.OffsetDateTime freeUntil, String consent, int dailyLimit, int dailyUsed,
            String reason, boolean proOnly, String model) {

        /**
         * 이 사람이 상대 대사를 들을 엔진 (reading.cast 「목소리 목록」). 쓸 수 있고 동의했고 남은 한도가 있으면 고품질, 아니면
         * 기기다. 앱의 고품질 목소리 스위치가 꺼져 있으면 기기다.
         */
        public Engine engine(boolean switchedOff) {
            return available && "granted".equals(consent) && dailyUsed < dailyLimit && !switchedOff ? Engine.CLOUD : Engine.DEVICE;
        }
    }

    /** 상대 대사를 읽는 엔진. 고품질(서버의 {@link VoiceEngine}) 또는 기기 목소리 모델. */
    public enum Engine { CLOUD, DEVICE }
    public record Result(String audioUrl, boolean cached, int expiresIn) {}
}
