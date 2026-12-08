package com.acttub.actingapi.reading.reading.app;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.reading.reading.app.CloudVoiceRepository.CacheEntry;
import com.acttub.actingapi.reading.reading.app.VoiceDirections.Direction;
import com.acttub.actingapi.reading.reading.domain.VoiceDirection;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class CloudVoiceService {
    private static final Logger LOG = LoggerFactory.getLogger(CloudVoiceService.class);
    public static final int EXPIRES_IN_SECONDS = 600;
    /** 한 요청의 한도. 화면의 한 줄(한 배역의 연속 대사)이 길 수 있어 나눠 만든다(SOMA-792). */
    public static final int MAX_CHARS = 5_000;
    /** Gemini에 한 번에 보내는 길이. 2026-10-21 실측: 200자 조각을 동시에 보내면 1,199자 줄이 10초, 370자 조각이면 743자 줄이 29~47초(앱 요청 제한 30초). */
    static final int CHUNK_CHARS = 200;
    private static final List<String> BREAKS = List.of(".!?…。！？\n", ",，、;", " ");
    public static final Map<String, String> VOICES;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String CACHE_FORMAT = "wav2";
    static {
        Map<String, String> voices = new LinkedHashMap<>();
        voices.put("M1", "Charon"); voices.put("M2", "Puck"); voices.put("M3", "Orus");
        voices.put("M4", "Fenrir"); voices.put("M5", "Enceladus"); voices.put("F1", "Kore");
        voices.put("F2", "Aoede"); voices.put("F3", "Leda"); voices.put("F4", "Zephyr"); voices.put("F5", "Callirrhoe");
        VOICES = Map.copyOf(voices);
    }

    private final CloudVoiceRepository repository;
    private final CloudVoiceStorage storage;
    private final VoiceSynthesizer synthesizer;
    private final CloudVoiceSettings settings;
    private final Clock clock;
    private final VoicePlan plan;
    private final UpcomingVoiceLines upcoming;
    private final Executor background;
    /** 줄의 말투·태그(SOMA-1231). 앱이 줄 id 를 보낼 때만 쓴다. */
    private final VoiceDirections directions;
    /**
     * 지금 만들고 있는 음성(캐시 열쇠 → 결과). 같은 줄을 앱과 미리 만들기가 동시에 요청해도 Gemini 는 한 번만 부른다(SOMA-949).
     * 서버 한 대 안에서만 막는다 — 배포 중 두 대가 겹치는 잠깐은 같은 줄을 두 번 만들 수 있다.
     */
    private final Map<String, CompletableFuture<CacheEntry>> making = new ConcurrentHashMap<>();
    /**
     * 오늘 고품질 목소리를 받은 회차(회차 → 날짜). 이미 시작한 리딩은 하루 한도를 넘어도 끝까지 같은 목소리로 읽는다(SOMA-949) —
     * 도중에 429를 받으면 앱이 남은 줄을 기기 목소리로 읽어 배역 목소리가 바뀐다. 새 회차는 한도를 그대로 지킨다. 서버를 다시
     * 띄우면 잊는다(그 뒤 첫 요청만 한도를 다시 본다). 월 한도는 이와 상관없이 지킨다.
     */
    private final Map<UUID, LocalDate> voicedSessions = new ConcurrentHashMap<>();
    /** 읽는 사람을 기다리는 동안 쉬는 방법(SOMA-1000). 시험에서만 바꾼다. */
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
     * @param upcoming 회차에서 방금 요청한 줄 뒤의 상대 대사를 찾는다 — 그 줄들을 미리 만들어 둔다(SOMA-949)
     * @param background 미리 만들기를 돌릴 곳. {@code null} 이면 가상 스레드
     */
    public CloudVoiceService(CloudVoiceRepository repository, CloudVoiceStorage storage,
            VoiceSynthesizer synthesizer, CloudVoiceSettings settings, Clock clock, VoicePlan plan,
            UpcomingVoiceLines upcoming, Executor background) {
        this(repository, storage, synthesizer, settings, clock, plan, upcoming, background, null);
    }

    /** @param directions 줄의 말투·태그(SOMA-1231). {@code null} 이면 태그를 붙이지 않는다 */
    public CloudVoiceService(CloudVoiceRepository repository, CloudVoiceStorage storage,
            VoiceSynthesizer synthesizer, CloudVoiceSettings settings, Clock clock, VoicePlan plan,
            UpcomingVoiceLines upcoming, Executor background, VoiceDirections directions) {
        this.repository = repository; this.storage = storage; this.synthesizer = synthesizer;
        this.settings = settings; this.clock = clock; this.plan = plan == null ? VoicePlan.NONE : plan;
        this.upcoming = upcoming == null ? UpcomingVoiceLines.NONE : upcoming;
        this.background = background == null ? Executors.newVirtualThreadPerTaskExecutor() : background;
        this.directions = directions == null ? VoiceDirections.NONE : directions;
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
                        REPLAY, false);
            }
        }
        return new Status(access.available(), inFreePeriod() ? settings.freeUntil() : null, repository.consent(userId),
                pro ? settings.proMonthlyLineCap() : settings.dailyLineCap(),
                pro ? repository.monthlyUsage(userId, YearMonth.from(today)) : repository.dailyUsage(userId, today),
                access.reason(), access == Access.PRO_ONLY);
    }

    public Result synthesize(UUID userId, String rawText, String preset, UUID sessionId) {
        return synthesize(userId, rawText, preset, sessionId, null);
    }

    /**
     * @param lineId 대본의 줄(SOMA-1231). 있으면 그 대본의 말투로 대사 앞에 태그를 붙여 만든다. 없거나 내 줄이 아니면 태그 없이
     *        예전과 똑같다(옛 앱)
     */
    public Result synthesize(UUID userId, String rawText, String preset, UUID sessionId, UUID lineId) {
        String text = rawText == null ? "" : rawText.trim();
        String voice = preset == null ? null : VOICES.get(preset);
        if (text.isEmpty() || text.length() > MAX_CHARS || voice == null) throw new ApiException(400, "invalid_voice_request");
        boolean pro = plan.pro(userId);
        Access access = access(userId, null, sessionId, pro);
        // 첫 리딩이 아닌 무료 회차는 이미 만든 줄만 준다(SOMA-1056). 새로 만들지도, 미리 만들지도 않는다.
        boolean replayOnly = access == Access.PRO_ONLY && sessionId != null;
        if (!access.available() && !replayOnly) throw unavailable(null);
        if (!"granted".equals(repository.consent(userId))) throw new ApiException(403, "cloud_voice_consent_required");
        if (replayOnly) {
            // 태그를 붙인 저장본이 없으면 태그 없이 만든 저장본(옛 앱)도 준다. 태그를 새로 묻지 않는다.
            for (String candidate : candidates(text, voice, known(userId, lineId))) {
                CacheEntry cached = repository.findCache(candidate);
                if (cached == null) continue;
                try {
                    return result(cached.objectKey(), true);
                } catch (RuntimeException error) {
                    throw unavailable(error);
                }
            }
            throw unavailable(null);
        }
        Direction direction = direct(userId, lineId);
        String tag = direction == null ? null : direction.tag();
        String hash = hash(settings.model(), voice, text, direction);
        CacheEntry cached = repository.findCache(hash);
        // 지금 읽는 줄보다 너무 앞선 줄은 읽는 사람이 다가올 때까지 만들지 않는다(SOMA-1000). 기다린 사이 다른 요청이 만들었을 수 있다.
        if (cached == null && !making.containsKey(hash) && waitForReader(userId, sessionId, text, preset)) {
            cached = repository.findCache(hash);
        }
        Result result;
        if (cached != null) {
            try {
                result = result(cached.objectKey(), true);
            } catch (RuntimeException error) {
                throw unavailable(error);
            }
        } else {
            CompletableFuture<CacheEntry> other = making.get(hash);
            // 미리 만들기가 이미 이 줄을 만드는 중이면 기다렸다 그것을 준다 — 사용량은 그쪽이 이미 셌다.
            if (other != null) {
                result = result(await(other).objectKey(), true);
            } else {
                String over = overCap(userId, sessionId, pro);
                if ("cloud_voice_monthly_limit".equals(over)) throw new ApiException(429, "cloud_voice_monthly_limit");
                if (over != null) throw new ApiException(429, "cloud_voice_daily_limit");
                Made made = make(userId, hash, text, voice, tag, pro);
                result = result(made.entry().objectKey(), !made.mine());
            }
        }
        markVoiced(sessionId);
        prepareNext(userId, sessionId, text, preset, lineId != null);
        return result;
    }

    /** 줄의 말투·태그. 모르면(줄 id 없음·남의 줄·읽기 실패) {@code null} — 태그 없이 만든다. */
    private Direction direct(UUID userId, UUID lineId) {
        if (lineId == null) return null;
        try {
            return directions.direct(userId, lineId);
        } catch (RuntimeException error) {
            return null;
        }
    }

    private Direction known(UUID userId, UUID lineId) {
        if (lineId == null) return null;
        try {
            return directions.known(userId, lineId);
        } catch (RuntimeException error) {
            return null;
        }
    }

    /** 이미 만든 음성을 찾을 열쇠 — 말투·태그를 붙인 것 먼저, 그다음 태그 없는 것(옛 앱이 만든 것). */
    private List<String> candidates(String text, String voice, Direction direction) {
        String plain = hash(settings.model(), voice, text);
        return direction == null ? List.of(plain) : List.of(hash(settings.model(), voice, text, direction), plain);
    }

    /**
     * 한도를 넘었으면 오류 코드를, 아니면 {@code null} 을 돌려준다. Pro는 계정별 월 한도(SOMA-949), 일반 계정은 하루 한도다.
     * 하루 한도는 오늘 이미 고품질 목소리로 읽기 시작한 회차는 넘지 않은 것으로 본다.
     */
    private String overCap(UUID userId, UUID sessionId, boolean pro) {
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        if (pro) {
            return repository.monthlyUsage(userId, YearMonth.from(today)) >= settings.proMonthlyLineCap()
                    ? "cloud_voice_monthly_limit" : null;
        }
        if (sessionId != null && today.equals(voicedSessions.get(sessionId))) return null;
        return repository.dailyUsage(userId, today) >= settings.dailyLineCap() ? "cloud_voice_daily_limit" : null;
    }

    private void markVoiced(UUID sessionId) {
        if (sessionId == null) return;
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        if (voicedSessions.put(sessionId, today) == null) voicedSessions.values().removeIf(day -> !day.equals(today));
    }

    /** 만든 음성과, 이 요청이 직접 만들었는지(아니면 다른 요청이 만든 것을 받았는지). */
    private record Made(CacheEntry entry, boolean mine) {}

    /** 이 줄을 만든다. 같은 줄을 누가 이미 만들고 있으면 새로 만들지 않고 그 결과를 기다린다. */
    private Made make(UUID userId, String hash, String text, String voice, String tag, boolean pro) {
        CompletableFuture<CacheEntry> mine = new CompletableFuture<>();
        CompletableFuture<CacheEntry> other = making.putIfAbsent(hash, mine);
        if (other != null) return new Made(await(other), false);
        CacheEntry entry = new CacheEntry(hash, "reading-voice/" + hash + ".wav");
        try {
            boolean recorded;
            try {
                byte[] wav = synthesizeChunks(text, voice, tag);
                storage.upload(entry.objectKey(), wav);
                LocalDate today = LocalDate.now(clock.withZone(SEOUL));
                // Pro는 월 한도 안에서만 기록한다 — 동시에 들어온 요청이 한도를 넘기지 않게 DB가 가른다(SOMA-949).
                if (pro) recorded = repository.recordSuccessWithinMonthlyCap(userId, today, entry, settings.model(), voice,
                        wav.length, clock.instant(), settings.proMonthlyLineCap());
                else {
                    repository.recordSuccess(userId, today, entry, settings.model(), voice, wav.length, clock.instant());
                    recorded = true;
                }
            } catch (RuntimeException error) {
                mine.completeExceptionally(error);
                throw unavailable(error);
            }
            if (!recorded) {
                ApiException limit = new ApiException(429, "cloud_voice_monthly_limit");
                mine.completeExceptionally(limit);
                throw limit;
            }
            mine.complete(entry);
            return new Made(entry, true);
        } finally {
            making.remove(hash, mine);
        }
    }

    /** 앱 요청 제한(30초)보다 조금 짧게 기다린다. */
    private static CacheEntry await(CompletableFuture<CacheEntry> other) {
        try {
            return other.get(25, TimeUnit.SECONDS);
        } catch (ExecutionException error) {
            if (error.getCause() instanceof ApiException limit) throw limit;
            throw unavailable(error.getCause());
        } catch (TimeoutException error) {
            throw unavailable(error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw unavailable(error);
        }
    }

    /** 방금 요청한 줄 뒤로 미리 만들어 둘 상대 대사 수(SOMA-949). */
    static final int LOOKAHEAD_LINES = 3;

    /**
     * 지금 읽는 줄에서 상대 대사 몇 줄 앞까지 만들어 주는지(SOMA-1000). 1.1.0 앱은 리딩을 시작하면 구간 끝까지 상대 대사를
     * 쉬지 않고 요청해, 금방 나가도 수백 줄이 만들어졌다. 새 줄은 중간값 2.5초에 만들어지고 한 줄 재생은 5~6초라 이 정도면 끊기지 않는다.
     */
    static final int MAX_AHEAD_LINES = 10;
    /** 너무 앞선 요청을 붙들고 읽는 위치가 따라오길 기다리는 최대 시간. 앱 요청 제한(30초)보다 짧다. */
    static final long HOLD_MILLIS = 20_000;
    static final long HOLD_POLL_MILLIS = 1_000;

    /**
     * 요청한 줄이 지금 읽는 줄보다 {@link #MAX_AHEAD_LINES}줄 넘게 앞서면 위치가 따라올 때까지 기다린다(SOMA-1000). 1.1.0 앱은 한 줄씩
     * 차례로 요청하므로, 붙들고 있는 동안 앱의 미리 만들기도 멈춘다. 읽는 사람이 다가오면 평소처럼 만들고, 끝내 멀면(나갔거나 멈췄다)
     * 409 로 거절한다 — 앱은 그 줄에 오면 다시 요청한다. 회차·줄을 모르거나 위치를 읽지 못하면 막지 않는다.
     *
     * @return 기다렸으면 {@code true}
     */
    private boolean waitForReader(UUID userId, UUID sessionId, String text, String preset) {
        if (sessionId == null || upcoming == UpcomingVoiceLines.NONE) return false;
        long waited = 0;
        while (true) {
            Integer ahead;
            try {
                ahead = upcoming.ahead(userId, sessionId, text, preset);
            } catch (RuntimeException error) {
                return waited > 0;
            }
            if (ahead == null || ahead <= MAX_AHEAD_LINES) return waited > 0;
            if (waited >= HOLD_MILLIS) throw new ApiException(409, "cloud_voice_too_far_ahead");
            try {
                pause.sleep(HOLD_POLL_MILLIS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw unavailable(error);
            }
            waited += HOLD_POLL_MILLIS;
        }
    }

    /**
     * 회차에서 이 줄 다음에 나올 상대 대사 {@link #LOOKAHEAD_LINES}줄을 뒤에서 동시에 만들어 둔다(SOMA-949). 1.1.0 앱은 한 줄씩
     * 차례로 요청해서 상대 대사가 이어지거나 빨리 넘기면 준비가 늦었다 — 서버가 앞서 만들어 두면 다음 요청은 저장본을 바로 받는다.
     * 응답을 늦추지 않고, 실패해도 아무 영향이 없다(그 줄은 앱이 요청할 때 평소처럼 만든다). 사용 조건·하루 한도는 앱 요청과 같다.
     */
    private void prepareNext(UUID userId, UUID sessionId, String text, String preset, boolean toned) {
        if (sessionId == null || upcoming == UpcomingVoiceLines.NONE) return;
        try {
            background.execute(() -> {
                try {
                    List<UpcomingVoiceLines.Line> next = upcoming.after(userId, sessionId, text, preset, LOOKAHEAD_LINES);
                    // 지금 읽는 줄에서 MAX_AHEAD_LINES줄 안쪽만 미리 만든다(SOMA-1000). 다음 줄들은 요청한 줄 바로 뒤로 이어진다.
                    if (!next.isEmpty()) {
                        Integer ahead = upcoming.ahead(userId, sessionId, text, preset);
                        if (ahead != null) next = next.subList(0, Math.max(0, Math.min(next.size(), MAX_AHEAD_LINES - ahead)));
                    }
                    if (next.isEmpty() || !access(userId, null, sessionId, plan.pro(userId)).available()) return;
                    for (UpcomingVoiceLines.Line line : next) background.execute(() -> prepare(userId, sessionId, line, toned));
                } catch (RuntimeException ignored) {
                    // 미리 만들기는 덤이다 — 앱 요청이 평소처럼 만든다.
                }
            });
        } catch (RuntimeException ignored) {
            // 실행기가 닫혔으면(종료 중) 미리 만들지 않는다.
        }
    }

    /** @param toned 앱이 줄 id 를 보냈다(SOMA-1231) — 앱이 다음에 요청할 열쇠와 같도록 그 줄의 태그를 붙여 만든다 */
    private void prepare(UUID userId, UUID sessionId, UpcomingVoiceLines.Line line, boolean toned) {
        try {
            String text = line.text() == null ? "" : line.text().trim();
            String voice = line.preset() == null ? null : VOICES.get(line.preset());
            if (text.isEmpty() || text.length() > MAX_CHARS || voice == null) return;
            Direction direction = toned ? direct(userId, line.lineId()) : null;
            String hash = hash(settings.model(), voice, text, direction);
            if (making.containsKey(hash) || repository.findCache(hash) != null) return;
            boolean pro = plan.pro(userId);
            if (overCap(userId, sessionId, pro) != null) return;
            make(userId, hash, text, voice, direction == null ? null : direction.tag(), pro);
        } catch (RuntimeException ignored) {
            // 실패한 줄은 앱이 요청할 때 다시 만든다.
        }
    }

    /** 긴 줄은 문장 단위로 나눠 동시에 만들고 하나의 WAV로 잇는다. 사용량은 화면의 줄 하나로 센다. */
    private byte[] synthesizeChunks(String text, String voice, String tag) {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<byte[]>> parts = chunks(text).stream()
                    .map(part -> pool.submit(() -> speak(part, voice, tag))).toList();
            List<byte[]> audio = new ArrayList<>();
            for (Future<byte[]> part : parts) audio.add(part.get());
            return WavPcm.join(audio);
        } catch (ExecutionException error) {
            throw error.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(error.getCause());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }

    /** 태그를 붙여 만든 소리가 글보다 너무 길면 같은 태그로 다시 만드는 횟수. 그래도 길면 태그 없이 만든다. */
    static final int TAG_RETRIES = 1;

    /**
     * 조각 하나를 만든다(SOMA-1231). 태그가 있으면 대사 앞에 붙이고, 만든 소리가 {@link VoiceDirection#tooLong} 이면(태그를 소리로
     * 읽었을 수 있다) {@link #TAG_RETRIES}번 다시, 그래도 길면 태그 없이 만든다. 받아쓰기로 확인하지 않는다(지연·비용).
     */
    private byte[] speak(String part, String voice, String tag) {
        if (tag == null) return synthesizer.synthesizePcm(part, voice);
        for (int attempt = 0; attempt <= TAG_RETRIES; attempt++) {
            byte[] audio = synthesizer.synthesizePcm(VoiceDirection.prompt(tag, part), voice);
            double seconds = WavPcm.seconds(audio);
            if (!VoiceDirection.tooLong(part, seconds)) return audio;
            // 글은 남기지 않는다 — 기준(VoiceDirection)을 고칠 때 볼 길이만.
            LOG.info("cloud voice tagged audio too long: chars={} seconds={} max={} attempt={}",
                    part.length(), String.format("%.2f", seconds), String.format("%.2f", VoiceDirection.maxSeconds(part)), attempt + 1);
        }
        return synthesizer.synthesizePcm(part, voice);
    }

    /** {@link #CHUNK_CHARS} 이하로 자른다. 문장 끝, 없으면 쉼표, 띄어쓰기 순으로 자를 곳을 찾고 그래도 없으면 한도에서 자른다. */
    static List<String> chunks(String text) {
        List<String> out = new ArrayList<>();
        String rest = text;
        while (rest.length() > CHUNK_CHARS) {
            int cut = breakBefore(rest);
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        out.add(rest);
        return out;
    }

    private static int breakBefore(String text) {
        for (String marks : BREAKS) {
            for (int at = CHUNK_CHARS; at > CHUNK_CHARS / 2; at--) {
                if (marks.indexOf(text.charAt(at - 1)) >= 0) return at;
            }
        }
        return Character.isHighSurrogate(text.charAt(CHUNK_CHARS - 1)) ? CHUNK_CHARS - 1 : CHUNK_CHARS;
    }

    /**
     * 무료 기간({@code READING_VOICE_FREE_UNTIL}) 안에는 누구나, 그 뒤에는 Pro 만 쓴다(2026-11-01부터 Pro 혜택).
     * 무료 배우도 (배우, 대본)마다 가장 먼저 시작한 리딩 회차 하나는 쓴다(SOMA-917) — 서버가 회차 표로 가리고 앱 값은 믿지 않는다.
     * Pro는 계정별 월 한도를 따로 적용하고, 일반 계정만 기존 서비스 전체 월 한도를 지킨다.
     */
    private Access access(UUID userId, UUID scriptId, UUID sessionId, boolean pro) {
        if (!settings.modelConfigured() || !storage.configured()) return Access.NONE;
        if (pro) return inFreePeriod() ? Access.FREE_PERIOD : Access.PRO;
        if (repository.monthlyUsage(YearMonth.from(LocalDate.now(clock.withZone(SEOUL)))) >= settings.monthlyLineCap()) return Access.NONE;
        if (inFreePeriod()) return Access.FREE_PERIOD;
        boolean first = sessionId != null ? repository.firstReadingSession(userId, sessionId)
                : scriptId != null && repository.firstReadingScript(userId, scriptId);
        return first ? Access.FIRST_READING : Access.PRO_ONLY;
    }

    /** 무료 재연습으로 열 때의 이유 값(SOMA-1056). */
    static final String REPLAY = "replay";

    /**
     * 회차 상대 대사가 지금 목소리로 전부 저장돼 있으면 그 줄 수, 아니면 0. 줄마다 말투·태그를 붙인 저장본이나 태그 없는 저장본(옛 앱)
     * 가운데 하나만 있으면 된다(SOMA-1231).
     */
    private int replayableLines(UUID userId, UUID sessionId) {
        try {
            List<UpcomingVoiceLines.Line> lines = upcoming.all(userId, sessionId);
            if (lines == null || lines.isEmpty()) return 0;
            List<UUID> ids = lines.stream().map(UpcomingVoiceLines.Line::lineId).filter(java.util.Objects::nonNull).distinct().toList();
            Map<UUID, Direction> known = ids.isEmpty() ? Map.of() : directions.knownAll(userId, ids);
            List<List<String>> perLine = new ArrayList<>(lines.size());
            for (UpcomingVoiceLines.Line line : lines) {
                String voice = VOICES.get(line.preset());
                if (voice == null) return 0;
                perLine.add(candidates(line.text().trim(), voice, line.lineId() == null ? null : known.get(line.lineId())));
            }
            java.util.Set<String> cached = repository.cachedAmong(perLine.stream().flatMap(List::stream).distinct().toList());
            return perLine.stream().allMatch(keys -> keys.stream().anyMatch(cached::contains)) ? lines.size() : 0;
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

    private Result result(String objectKey, boolean cached) {
        return new Result(storage.playbackUrl(objectKey, EXPIRES_IN_SECONDS), cached, EXPIRES_IN_SECONDS);
    }

    private static ApiException unavailable(Throwable cause) {
        return ApiException.external(503, "cloud_voice_unavailable",
                cause == null ? new IllegalStateException("cloud voice is unavailable") : cause);
    }

    /**
     * 캐시 키. 끝의 {@link #CACHE_FORMAT}은 저장 파일 형식의 판이다 — 2026-10-01~02에 WAV를 두 번 싸서
     * 저장한 파일(틱·지지직)을 다시 내주지 않으려고 올렸다.
     */
    static String hash(String model, String voice, String text) {
        return Hashing.sha256Hex(model + "\n" + voice + "\n" + text + "\n" + CACHE_FORMAT);
    }

    /**
     * 말투를 붙여 만든 음성의 캐시 키(SOMA-1231). 말투와 실제로 붙인 태그를 넣어 말투마다 음성이 섞이지 않게 한다. 말투가 없으면
     * {@link #hash(String, String, String)} 그대로라 옛 앱의 저장본을 그대로 쓴다. 길이 안전장치가 태그를 떼고 만든 소리도 이 키로
     * 둔다 — 다음 요청이 같은 줄을 다시 만들지 않게.
     */
    static String hash(String model, String voice, String text, Direction direction) {
        if (direction == null) return hash(model, voice, text);
        return Hashing.sha256Hex(model + "\n" + voice + "\n" + text + "\n" + CACHE_FORMAT
                + "\ntone:" + direction.tone() + "\ntag:" + direction.tag());
    }

    /** dailyLimit/dailyUsed는 구버전 호환 필드다. Pro에게는 한국 달력 월의 한도·사용량을 담는다. */
    public record Status(boolean available, java.time.OffsetDateTime freeUntil, String consent, int dailyLimit, int dailyUsed,
            String reason, boolean proOnly) {}
    public record Result(String audioUrl, boolean cached, int expiresIn) {}
}
