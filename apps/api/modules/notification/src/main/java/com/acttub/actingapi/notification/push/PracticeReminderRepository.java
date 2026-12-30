package com.acttub.actingapi.notification.push;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.acttub.actingapi.platform.text.DottedVersion;
import com.acttub.actingapi.reading.reading.RecentScriptTexts;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인화 연습 알림의 저장소(SOMA-720, V47). 읽기만 하는 질의 몇 개와, 보낼 자리를 선점하는 한 문장이다.
 *
 * <p>연습 사건은 저녁 리마인드와 같은 목록에서 대본(scripts)만 뺀 것이다 — 대본을 올리는 것은 연습이 아니다.
 * 코칭 = 영상·연습·코치 메시지, 리딩 = 리딩 회차·리딩 녹음·암기 상태.
 *
 * <p>자기 표({@code practice_reminder_sends}·{@code push_tokens})만 쓰는 문장은 Spring Data·HQL 이다. 후보·연속 일수·이어 하기·
 * 숙제·올려 둔 영상·안 읽은 대본은 다른 기능의 표를 한 질의로 읽어 native SQL 로 둔다 — 그 기능들에 이
 * 조회를 내주는 Port 가 없고, 다른 feature 의 Schema Entity 를 import 하지 않는다(apps/api/CONTRACT.md §5-1·§5-9).
 */
@Repository
public class PracticeReminderRepository {
    /**
     * 보낼 수 있는 회원 한 명의 요약. 활성 회원이고 토글이 켜져 있으며 앱 판이 기준 이상인 토큰이 있다.
     *
     * @param firstPracticeAt  D 의 첫 연습 시각. 연습한 적이 없으면 가입 시각
     * @param lastPracticeDay  D(한국 날짜). 연습한 적이 없으면 가입일
     * @param neverPracticed   연습한 적이 한 번도 없다
     * @param lastWasReading   가장 최근 연습 사건이 리딩이다
     * @param practicedToday   오늘(한국) 연습 사건이 있다
     * @param sentToday        오늘 이미 보낸 칸('practice'·'streak')
     */
    public record Candidate(UUID userId, List<PushTarget> targets, Instant firstPracticeAt, LocalDate lastPracticeDay,
                     boolean neverPracticed, boolean lastWasReading, boolean practicedToday, Set<String> sentToday) {}


    private static final Pattern ENDS_WITH_QUESTION = Pattern.compile("[?\uFF1F][\\s\"'\u201D\u2019)\\]]*$");
    private static final int SCRIPT_LIMIT = 5;
    private static final int LINE_LIMIT = 2000;

    private final PracticeReminderSendJpaRepository sends;
    private final PushTokenJpaRepository tokens;
    private final RecentScriptTexts recentScripts;

    PracticeReminderRepository(PracticeReminderSendJpaRepository sends,
            PushTokenJpaRepository tokens, RecentScriptTexts recentScripts) {
        this.recentScripts = recentScripts;
        this.sends = sends;
        this.tokens = tokens;
    }

    @Transactional(readOnly = true)
    public List<Candidate> candidates(LocalDate today, Instant windowStart, String minimumAppVersion) {
        List<Tuple> rows = sends.candidates(today.toString(), windowStart.atOffset(ZoneOffset.UTC));
        if (rows.isEmpty()) return List.of();

        List<UUID> ids = rows.stream().map(row -> row.get("user_id", UUID.class)).toList();
        Map<UUID, List<PushTarget>> targets = new LinkedHashMap<>();
        for (PushTokenEntity token : tokens.findByUserIdInOrderByUserIdAscCreatedAtAsc(ids)) {
            // 버전을 모르는 단말에는 보내지 않는다.
            if (DottedVersion.compare(token.appVersion, minimumAppVersion).orElse(-1) < 0) continue;
            targets.computeIfAbsent(token.userId, ignored -> new ArrayList<>())
                    .add(new PushTarget(token.token, token.locale));
        }

        List<Candidate> candidates = new ArrayList<>();
        for (Tuple row : rows) {
            UUID userId = row.get("user_id", UUID.class);
            List<PushTarget> userTargets = targets.get(userId);
            if (userTargets == null) continue;
            Set<String> sent = new HashSet<>();
            String sentSlots = row.get("sent_slots", String.class);
            if (sentSlots != null && !sentSlots.isBlank()) sent.addAll(List.of(sentSlots.split(",")));
            candidates.add(new Candidate(userId, List.copyOf(userTargets), row.get("first_at", Instant.class),
                    LocalDate.parse(row.get("last_day", String.class)),
                    row.get("never_practiced", Boolean.class), "reading".equals(row.get("last_kind", String.class)),
                    row.get("practiced_today", Boolean.class), Set.copyOf(sent)));
        }
        return List.copyOf(candidates);
    }

    /**
     * 앱의 연속 일수와 같은 기준의 날: 노트가 생긴 코칭 회차(회차 생성일), 끝까지 읽은 리딩 회차(시작일), 올린 참여작.
     * 숨긴 기록도 센다 — 앱은 기기에 쌓은 연습일을 합치므로 숨겨도 그날은 남는다.
     */
    @Transactional(readOnly = true)
    public Set<LocalDate> countedPracticeDays(UUID userId, LocalDate since) {
        var start = since.atStartOfDay(SEOUL).toInstant().atOffset(ZoneOffset.UTC);
        return sends.countedPracticeDays(userId, start).stream().map(LocalDate::parse)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Transactional(readOnly = true)
    public ReminderContent.Resume latestOpenQuestion(UUID userId) {
        List<Tuple> rows = sends.latestOpenQuestion(userId);
        if (rows.isEmpty()) return null;
        Tuple row = rows.getFirst();
        String text = row.get("last_text", String.class);
        if (Boolean.TRUE.equals(row.get("reminded", Boolean.class)) || !"open".equals(row.get("status", String.class)) || !"ai".equals(row.get("last_role", String.class))
                || text == null || !ENDS_WITH_QUESTION.matcher(text.strip()).find()) {
            return null;
        }
        UUID practiceId = row.get("practice_id", UUID.class);
        return new ReminderContent.Resume(row.get("conversation_id", UUID.class), practiceId,
                row.get("answered", Boolean.class), text, sensitive(userId, row.get("practice_title", String.class)));
    }

    /** 숨긴 묶음과 대체 문구를 빼고 가장 최근 노트를 본다. 일지의 다음 촬영 문구는 노트 종류보다 먼저 본다. */
    @Transactional(readOnly = true)
    public ReminderContent.Homework latestHomework(UUID userId) {
        List<Tuple> rows = sends.latestHomework(userId);
        if (rows.isEmpty()) return null;
        Tuple row = rows.getFirst();
        // 배우 일지의 「다음에 해 볼 것」(배우가 직접 정한 것, SOMA-720)이 있으면 노트의 제안보다 먼저 쓴다.
        String journalNext = row.get("journal_next", String.class);
        if (journalNext != null) {
            return new ReminderContent.Homework(row.get("practice_id", UUID.class), journalNext,
                    sensitive(userId, row.get("practice_title", String.class)));
        }
        String nextTake = row.get("next_take", String.class);
        if (!"action".equals(row.get("kind", String.class)) || nextTake == null || nextTake.isBlank()) return null;
        return new ReminderContent.Homework(row.get("practice_id", UUID.class), nextTake,
                sensitive(userId, row.get("practice_title", String.class)));
    }

    /**
     * 잠금 화면에서 지울 말. 연습(practices)에는 대본 연결이 없어 그 연습의 대본을 정확히 알 수 없다.
     * 연습 제목과, 이 회원이 최근 만지거나 올린 대본 다섯 개의 제목·인물 이름·대사 줄을 모두 후보로 쓴다.
     */
    private List<String> sensitive(UUID userId, String practiceTitle) {
        RecentScriptTexts.Texts scripts = recentScripts.of(userId, SCRIPT_LIMIT, LINE_LIMIT);
        List<String> titles = new ArrayList<>();
        titles.add(practiceTitle);
        titles.addAll(scripts.titles());
        return ReminderTextTrimmer.sensitiveTerms(titles, scripts.characterNames(), scripts.lines());
    }

    @Transactional(readOnly = true)
    public UUID latestPendingVideo(UUID userId, Instant since) {
        return sends.latestPendingVideo(userId, since.atOffset(ZoneOffset.UTC));
    }

    @Transactional(readOnly = true)
    public UUID latestUnreadScript(UUID userId, Instant since) {
        return sends.latestUnreadScript(userId, since.atOffset(ZoneOffset.UTC));
    }

    @Transactional(readOnly = true)
    public Map<String, Integer> sentCountsByKind(UUID userId, LocalDate since) {
        Map<String, Integer> counts = new HashMap<>();
        for (PracticeReminderSendJpaRepository.KindCount row : sends.countByKindSince(userId, since)) {
            counts.put(row.kind(), row.sent().intValue());
        }
        return Map.copyOf(counts);
    }

    @Transactional(readOnly = true)
    public Map<String, LocalDate> recentTemplates(UUID userId, LocalDate since) {
        Map<String, LocalDate> used = new HashMap<>();
        for (PracticeReminderSendJpaRepository.TemplateDay row : sends.lastDayByTemplateSince(userId, since)) {
            used.put(row.templateId(), row.day());
        }
        return Map.copyOf(used);
    }

    /** 영향 행 수가 1 이면 선점했다. 겹치면(같은 회원·날·칸, 또는 같은 대화) 0 이다. */
    @Transactional
    public boolean claim(UUID userId, LocalDate day, ReminderCopy copy) {
        return sends.claim(userId, day, copy.kind().slot(), copy.kind().wire(),
                copy.skippedDays(), copy.templateId(), copy.conversationId()) == 1;
    }
}
