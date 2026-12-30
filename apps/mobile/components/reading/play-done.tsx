import Feather from '@expo/vector-icons/Feather';
import { useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { Pressable, StyleSheet, Text, View, type ScrollViewInstance } from 'react-native';

import { useOnMount } from '@/hooks/use-on-mount';
import { runTask } from '@/lib/run-task';
import { useAppDialog } from '@/components/app-dialog';
import { CommunityPromptRows } from '@/components/community-prompt-rows';
import { DiffText } from '@/components/diff-text';
import { InviteShareRow } from '@/components/invite-card';
import { ReadingAfterCard } from '@/components/reading-after-card';
import { ReadingRating } from '@/components/reading-rating';
import { ReadingNextStep } from '@/components/reading/next-step';
import { StreakCelebrationScreen } from '@/components/streak-celebration-screen';
import { Button, TextButton } from '@/components/ui/buttons';
import { DoneScreen } from '@/components/ui/done-screen';
import { InfoBanner } from '@/components/ui/info-banner';
import { MASCOT as MASCOT_IMG, type MascotPose } from '@/components/ui/mascot';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useAppRating } from '@/hooks/use-app-rating';
import { logEvent } from '@/lib/analytics';
import type { useFullScreenAd } from '@/lib/full-screen-ad';
import { translate as t } from '@/lib/i18n';
import { buildRecentActivity } from '@/lib/practice-activity';
import { markFirstUseDone } from '@/lib/practice/first-use-graduation';
import { setContinueOrigin } from '@/lib/practice/session-state';
import type { monologueResults } from '@/lib/reading/monologue';
import { coversWholeScript, pickNextStep } from '@/lib/reading/next-step';
import { onRecordingQueueChange, pendingRecordingUploads, retryRecordingUploads } from '@/lib/reading/recording-runner';
import { readingCoachScene, wrapUpProgress } from '@/lib/reading/redesign-748';
import { sceneLabelAt } from '@/lib/reading/scenes';
import { scriptErrorMessage } from '@/lib/reading/script-errors';
import { buildStartBody } from '@/lib/reading/session-plan';
import { readDialogueCount, type DifferentView } from '@/lib/reading/session-results';
import { mmss, type RunState } from '@/lib/reading/session-run';
import { setCurrentSession, startSession, type MaskMode, type SavedScript } from '@/lib/reading/store';
import type { SessionDetail } from '@/lib/reading/types';
import { newRequestId } from '@/lib/request-id';
import { celebrationDots, readLastSeenStreak, readLastSeenStreakDay, writeLastSeenStreak, type CelebrationDot } from '@/lib/streak-celebration';

/** 완료 화면이 뜬 뒤 버튼을 받지 않는 시간 — 실행 중 [다음]을 연타하다 새 연습이 바로 시작되지 않게(SOMA-772). */
const DONE_LOCK_MS = 800;
/** 끝난 화면은 들어올 때마다 밝은 자세 하나, 세지 않은 회차는 민망한 자세(10/25 피드백). 'smug' 는 못마땅해 보여 뺐다(10/28 폰 확인). */
const DONE_POSES: readonly MascotPose[] = ['love', 'jump', 'dance', 'wink', 'bow'];
const NOT_COUNTED_POSE: MascotPose = 'flat';
const FIRST_DONE_POSE: MascotPose = 'jump';

/** 리딩을 끝낸 화면(R9.23) — 세지 않은 회차 · 첫 리딩 · 독백 · 그 밖의 넷 가운데 하나를 그린다. */
export function ReadingDone({ run, session, script, myNames, maskMode, monologue, listenAll, handsFree, compares, monoResult, different, completed, stoppedEarly, first, firstStopped, showFullScreenAd }: {
  run: RunState;
  session: SessionDetail;
  script: SavedScript;
  myNames: string[];
  maskMode: MaskMode;
  monologue: boolean;
  listenAll: boolean;
  handsFree: boolean;
  /** 받아쓰기를 쓴 회차라 말한 것을 원문과 비교한다. */
  compares: boolean;
  monoResult: ReturnType<typeof monologueResults> | null;
  different: DifferentView;
  /** 연습으로 센 회차 — 내 대사를 한 줄도 못 읽고 그만두면 세지 않는다(10/29). */
  completed: boolean;
  /** 멈춘 채 「그만하기」로 끝냈다. */
  stoppedEarly: boolean;
  /** 첫 리딩이다. */
  first: boolean;
  /** 첫 리딩의 「그만 읽기」로 끝냈다. */
  firstStopped: boolean;
  /** 첫 사용자인지를 리딩을 시작할 때 붙잡아 두는 훅이라 실행 화면이 넘겨 준다. */
  showFullScreenAd: ReturnType<typeof useFullScreenAd>;
}) {
  const router = useRouter();
  const { alert, dialog } = useAppDialog();
  // 대본을 끝까지 읽으면 앱 평가를 묻는다(7일 간격·최대 3번, SOMA-494).
  const { after: askRating, element: ratingCard } = useAppRating();
  // 한 번 들어온 동안은 같은 자세 — 다시 그릴 때마다 바뀌면 깜빡여 보인다.
  const [donePose] = useState(() => DONE_POSES[Math.floor(Math.random() * DONE_POSES.length)]);
  const [doneLocked, setDoneLocked] = useState(true);
  const [restarting, setRestarting] = useState(false);
  const busy = doneLocked || restarting;
  /** 아직 올리는 중인 녹음 수. 세기 전에는 null — 다 올라간 것으로 보지 않는다. */
  const [pendingUploads, setPendingUploads] = useState<number | null>(null);
  /** 첫 리딩을 마치고 홈으로 가기 전에 띄우는 불꽃 축하(11/2 폰 QA: 끝 → 불꽃 → 기존 홈 순서). */
  const [firstFlame, setFirstFlame] = useState<CelebrationDot[] | null>(null);
  /** [다시 읽기]의 회차 요청 id(시작 줄마다) — 실패 뒤 다시 눌러도 같은 회차 하나가 된다. */
  const requestIds = useRef<Record<string, string>>({});
  // 「이번 리딩 어땠나요?」 한 줄 칸을 누르면 키보드 위로 올린다(10/26 폰: 키보드에 가렸다).
  const scrollRef = useRef<ScrollViewInstance | null>(null);
  const liftRatingInput = useCallback(() => {
    setTimeout(() => scrollRef.current?.scrollToEnd({ animated: true }), 250);
  }, []);

  useOnMount(() => {
    const timer = setTimeout(() => setDoneLocked(false), DONE_LOCK_MS);
    // 결과로 넘어갈 때 전면 광고(SOMA-1085) — 별점 묻기는 광고를 닫은 뒤에 한다(둘이 겹치지 않게). 세지 않는 회차는 묻지 않는다.
    void (async () => {
      await showFullScreenAd('reading_done_full');
      if (completed) void askRating({ kind: 'reading' });
    })();
    return () => clearTimeout(timer);
  });

  useEffect(() => {
    let live = true;
    const count = (n: number) => live && setPendingUploads(n);
    void pendingRecordingUploads().then(count);
    const off = onRecordingQueueChange(count);
    return () => {
      live = false;
      off();
    };
  }, []);
  // 큐가 빌 때까지 코칭 카드·발음 보고서 줄을 숨긴다. 마지막 올리기가 잠깐 실패해도 다음 녹음이 없으니 이 화면이 떠 있는 동안
  // 정해진 간격으로 다시 보낸다(SOMA-1175).
  const uploading = !!pendingUploads;
  useEffect(() => (uploading ? retryRecordingUploads() : undefined), [uploading]);

  /** 리딩 마무리 → 코칭 새 연습. 대본 제목·장면·내 배역을 장면 칸에 채워 넘긴다(SOMA-772). */
  const toCoach = () => {
    setContinueOrigin({
      kind: 'reading',
      scene: readingCoachScene({ title: script.title, lineIds: run.lineIds, scenes: script.scenes, startIndex: run.startIndex, myRoles: myNames, t }),
      scriptId: script.id,
    });
    logEvent('reading_to_coach', { reading_session_id: session.id });
    router.replace({ pathname: '/record-video', params: { mode: 'ai', next: 'upload' } });
  };

  /** @param startLineId 독백 결과의 「여기부터 다시」 — 그 문장부터 구간 끝까지 새 회차(SOMA-597). 없으면 같은 구간. */
  const readAgain = async (startLineId?: string) => {
    if (busy) return;
    setRestarting(true);
    await runTask(
      async () => {
        const from = startLineId ?? session.start_line_id;
        requestIds.current[from] = requestIds.current[from] ?? newRequestId();
        const next = await startSession(
          script.id,
          buildStartBody({
            requestId: requestIds.current[from],
            myCharacterIds: session.my_character_ids,
            startLineId: from,
            endLineId: session.end_line_id,
            // 다시 읽기도 같은 방식으로 — 자동 넘김(timed)·전체 듣기 회차가 말하기 회차로 바뀌어 마이크를 묻지 않게(11/1 폰 확인).
            advance: session.advance,
            record: session.record,
          }),
        );
        setCurrentSession(next);
        router.replace('/reading/play');
      },
      (e) => void alert({ title: t('reading.startFailed'), message: scriptErrorMessage(e) }),
      () => setRestarting(false),
    );
  };

  const roles = listenAll ? t('reading.listenAllRole') : myNames.join(', ');
  // 「홈으로 가기」·「다른 대본으로」 — replace 하면 탭 묶음이 하나 더 쌓여 뒤로가기가 엉뚱한 탭으로 가서, 이미 있는 탭까지 내려간다(SOMA-853).
  const goHome = () => router.dismissTo('/(tabs)');
  // 다음 행동 순서(SOMA-1048 D안): 요약 바로 아래 「다른 대본으로」(Button/Text), 아래 고정 바에 「↻ 다시 읽기」(Button/Text-link)와
  // 맨 아래 주 버튼 「홈으로 가기」. 다시 읽기가 있는 끝 상태는 모두 이 규칙을 쓴다.
  const otherScript = <TextButton label={t('reading.otherScript')} onPress={() => router.dismissTo('/practice?mode=reading')} />;
  const readAgainButton = (
    <TextButton
      tone="accent"
      label={t('reading.readAgain')}
      icon={<Feather name="rotate-ccw" size={16} color={palette.blueDeep} />}
      onPress={() => void readAgain()}
      disabled={busy}
      loading={restarting}
      loadingLabel={t('loadingText.preparing')}
    />
  );
  const summary = (line: string, extra?: ReactNode) => (
    <View style={styles.doneSummary}>
      <Text style={styles.doneSummaryText}>{line}</Text>
      {!!pendingUploads && <Text style={styles.doneMeta}>{t('reading.recordingPending', { count: pendingUploads })}</Text>}
      {extra}
    </View>
  );
  // 「내일 할 것」·알림 행(SOMA-1234) — 센 회차로 끝난 화면의 요약 상자 안에만 넣는다.
  const nextStep = (
    <ReadingNextStep
      step={pickNextStep({ lines: run.lines, lineIds: run.lineIds, scenes: script.scenes, startIndex: run.startIndex, endIndex: run.endIndex, maskMode, t })}
    />
  );
  const note = (text: string, icon?: 'info' | 'wifi-off') => <InfoBanner body={text} icon={icon} />;
  const rating = completed && <ReadingRating sessionId={session.id} onInputFocus={liftRatingInput} />;
  // 발음 보고서는 녹음한 회차에만 — 자동 넘김·듣기만은 녹음이 없어 「읽은 줄이 없어요」만 나온다(11/2 QA).
  const recorded = !listenAll && !handsFree && session.record !== false;
  const reportRow = completed && recorded ? <ReadingAfterCard sessionId={session.id} ready={pendingUploads === 0} part="report" /> : null;
  // 게시판으로 이어 주기(SOMA-1054) — 센 회차에만, 코칭 카드 아래. 회원이 아니면 줄이 그려지지 않는다.
  const communityRows = completed && (
    <CommunityPromptRows
      input={{
        work: script.title,
        role: listenAll ? null : myNames.join(', '),
        scene: sceneLabelAt({ title: script.title, scenes: script.scenes, lineIds: run.lineIds, index: run.startIndex }, t),
      }}
    />
  );

  if (!completed && !firstStopped) {
    return (
      <>
        <DoneScreen mascot={MASCOT_IMG[NOT_COUNTED_POSE]} mascotMotion="none" title={t('reading.notCountedTitle')} onHome={goHome} homeDisabled={doneLocked} footer={readAgainButton}>
          <View style={styles.doneBody}>
            <View style={styles.doneHead}>
              <Text style={styles.doneDesc}>{t('reading.notCountedBody')}</Text>
              <Text style={styles.doneDesc}>{script.title}</Text>
            </View>
            {summary(`${roles} · ${mmss(run.elapsedMs)}`)}
            {otherScript}
            {ratingCard}
          </View>
        </DoneScreen>
        {dialog}
      </>
    );
  }
  if (first) {
    const total = wrapUpProgress(run.lines, run.endIndex).total;
    // 첫 연습으로 센 회차(끝까지 갔거나 멈췄어도 내 대사를 읽은 회차)면 첫 사용자를 벗어난 것이다. 홈에 가기 전에 여기서
    // 불꽃을 먼저 보여 준다 — 전에는 끝 → 첫 사용자 홈 → 기존 홈 → 불꽃 순서로 바뀌어 어색했다(11/2 폰 QA).
    // 이미 불꽃을 본 계정(마지막으로 본 연속일이 있음)은 홈이 규칙대로 축하한다.
    const homeAfterFirst = async () => {
      if (!completed) return goHome();
      void markFirstUseDone('read');
      const [seen, seenDay] = await Promise.all([readLastSeenStreak(), readLastSeenStreakDay()]);
      if (seen >= 1 && seenDay !== null) return goHome();
      setFirstFlame(celebrationDots(buildRecentActivity([{ created_at: new Date().toISOString() }]).days));
    };
    return (
      <>
        <DoneScreen mascot={MASCOT_IMG[FIRST_DONE_POSE]} mascotMotion={completed ? 'celebrate' : 'none'} title={t(completed && !stoppedEarly ? 'reading.firstDoneTitle' : 'reading.firstStopTitle')} scriptName={script.title} onHome={() => void homeAfterFirst()} homeDisabled={doneLocked} footer={readAgainButton}>
          <View style={styles.doneBody}>
            {summary(
              t('reading.firstDoneMeta', { roles, total, count: readDialogueCount(run.lines, run.startIndex, run.endIndex) }),
              completed && !stoppedEarly ? nextStep : null,
            )}
            {otherScript}
            {ratingCard}
          </View>
        </DoneScreen>
        {dialog}
        {firstFlame && (
          <StreakCelebrationScreen
            streak={1}
            dots={firstFlame}
            onDone={() => {
              void writeLastSeenStreak(1);
              setFirstFlame(null);
              goHome();
            }}
          />
        )}
      </>
    );
  }
  if (monologue) {
    const compared = compares && !!monoResult;
    const total = monoResult?.rows.length ?? 0;
    // 한 문장도 못 받아썼으면 축하 대신 소리를 못 들었다고 말한다(SOMA-1235, 12/9 폰 QA).
    const noneHeard = compared && total > 0 && monoResult!.missed === total;
    const statusLabel = { read: t('reading.monologueStatusRead'), missed: t('reading.monologueStatusMissed'), different: t('reading.monologueStatusDifferent') };
    return (
      <>
        <DoneScreen mascot={MASCOT_IMG[noneHeard ? NOT_COUNTED_POSE : donePose]} mascotMotion={noneHeard ? 'none' : undefined} title={t(noneHeard ? 'reading.monologueNoneHeardTitle' : 'reading.monologueDoneTitle')} onHome={goHome} homeDisabled={doneLocked} mascotTop scrollRef={scrollRef} footer={<>{reportRow}{readAgainButton}</>}>
          <View style={styles.doneBody}>
            <View style={styles.doneHead}>
              {compared && (
                <Text style={styles.doneDesc}>
                  {monoResult!.missed > 0 ? t('reading.monologueMissed', { total, count: monoResult!.missed }) : t('reading.monologueAllRead', { total })}
                </Text>
              )}
              <Text style={styles.doneDesc}>{script.title}</Text>
            </View>
            {summary(`${roles} · ${mmss(run.elapsedMs)}`, completed ? nextStep : null)}
            {otherScript}
            {completed && (
              <>
                <ReadingAfterCard sessionId={session.id} ready={pendingUploads === 0} part="coach" />
                <Button
                  size="md"
                  label={t('reading.recordForCoach')}
                  icon={<Feather name="video" size={16} color={palette.onAccent} />}
                  onPress={toCoach}
                  disabled={doneLocked}
                  style={styles.doneCoach}
                />
              </>
            )}
            {communityRows}
            {!compared ? (
              note(t('reading.noSttNote'), 'info')
            ) : (
              <View style={styles.resultCard}>
                {monoResult!.rows.map((r, k) =>
                  r.status === 'missed' ? (
                    <Pressable
                      key={r.lineId}
                      style={[styles.monoRow, k < total - 1 && styles.monoDivider]}
                      onPress={() => void readAgain(r.lineId)}
                      disabled={busy}
                      accessibilityRole="button"
                      ph-label="reading_monologue_retry_from">
                      <Text style={styles.monoRowText}>{`${k + 1}. ${r.text}`}</Text>
                      <Text style={styles.monoTagMissed}>{`${statusLabel.missed} · ${t('reading.monologueRetryFrom')}`}</Text>
                    </Pressable>
                  ) : (
                    <View key={r.lineId} style={[styles.monoRow, k < total - 1 && styles.monoDivider]}>
                      <Text style={styles.monoRowText}>{`${k + 1}. ${r.text}`}</Text>
                      <Text style={styles.monoTag}>{statusLabel[r.status]}</Text>
                    </View>
                  ),
                )}
              </View>
            )}
            {rating}
            {ratingCard}
            {completed && <InviteShareRow />}
          </View>
        </DoneScreen>
        {dialog}
      </>
    );
  }
  const readCount = readDialogueCount(run.lines, run.startIndex, run.endIndex);
  const wholeScript = coversWholeScript(run.lines, run.startIndex, run.endIndex);
  // 전체 듣기·핸즈프리는 말하지 않았으니 비교하지 않는다.
  const listened = listenAll || handsFree;
  const compared = compares && !listened;
  const textOf = (lineId: string) => run.lines[run.lineIds.indexOf(lineId)]?.text ?? '';
  return (
    <>
      <DoneScreen mascot={MASCOT_IMG[donePose]} title={t('reading.completeTitle')} scriptName={script.title} onHome={goHome} homeDisabled={doneLocked} mascotTop scrollRef={scrollRef} footer={<>{reportRow}{readAgainButton}</>}>
        <View style={styles.doneBody}>
          {summary(t('reading.doneLineStats', { roles, count: readCount, time: mmss(run.elapsedMs) }), completed ? nextStep : null)}
          {!wholeScript && <Text style={styles.doneMeta}>{t('reading.donePartialNote')}</Text>}
          {otherScript}
          {completed && !listened && <ReadingAfterCard sessionId={session.id} ready={pendingUploads === 0} part="coach" />}
          {communityRows}
          {listened ? (
            note(t('reading.listenDoneNote'), 'info')
          ) : !compared ? (
            note(t('reading.noSttNote'), 'info')
          ) : different.kind === 'waiting' ? (
            note(t('reading.differentWaiting'))
          ) : different.kind === 'later' ? (
            note(t('reading.differentLater'), 'wifi-off')
          ) : different.kind === 'ready' && different.lines.length > 0 ? (
            <View style={styles.resultCard}>
              <View style={styles.diffHead}>
                <Text style={styles.diffTitle}>{t('reading.differentTitle')}</Text>
                <Text style={styles.diffCount}>{t('reading.differentCount', { count: different.lines.length })}</Text>
              </View>
              {different.lines.slice(0, 2).map((d) => (
                <View key={d.line_id} style={styles.diffRow}>
                  <Text style={styles.doneMeta}>{t('reading.lineNo', { n: d.dialogue_no })}</Text>
                  <DiffText text={textOf(d.line_id)} different={d} />
                </View>
              ))}
              <TextButton tone="accent" label={t('reading.seeAll')} onPress={() => router.push('/reading/diff')} />
            </View>
          ) : null}
          {rating}
          {ratingCard}
          {/* 친구 초대(SOMA-865) — 센 회차로 끝났을 때만. 서버가 기능을 닫아 두었으면 그리지 않는다. */}
          {completed && <InviteShareRow />}
        </View>
      </DoneScreen>
      {dialog}
    </>
  );
}

const styles = StyleSheet.create({
  doneBody: { gap: space[4] },
  doneHead: { gap: space[2], marginTop: -space[1] },
  doneDesc: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  doneMeta: { ...type.caption, color: palette.textMeta, textAlign: 'center' },
  doneSummary: { backgroundColor: palette.bgSubtle, borderRadius: radius.lg, padding: space[4], gap: space[1], alignItems: 'center' },
  doneSummaryText: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  doneCoach: { alignSelf: 'center' },
  resultCard: { borderColor: palette.border, borderWidth: 1, borderRadius: radius.lg, paddingHorizontal: space[4], paddingVertical: space[2], gap: space[2] },
  diffHead: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', borderBottomColor: palette.border, borderBottomWidth: 1, paddingVertical: space[2] },
  diffTitle: { ...type.body2Bold, color: palette.text },
  diffCount: { ...type.micro, color: palette.amber, backgroundColor: palette.amberSoft, borderRadius: radius.full, paddingHorizontal: space[2], paddingVertical: 2, overflow: 'hidden' },
  diffRow: { gap: space[1], alignItems: 'flex-start' },
  monoRow: { gap: space[1], paddingVertical: space[3] },
  monoDivider: { borderBottomColor: palette.border, borderBottomWidth: 1 },
  monoRowText: { ...type.body2Bold, color: palette.text },
  monoTag: { ...type.caption, color: palette.textMeta },
  monoTagMissed: { ...type.captionBold, color: palette.amber },
});
