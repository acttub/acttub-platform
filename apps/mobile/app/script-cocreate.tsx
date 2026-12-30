import { Image } from 'expo-image';
import { Stack, useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useFirstReading } from '@/hooks/use-first-reading';
import { FIRST_READING_HREF } from '@/lib/reading/first-reading';
import { useCallback, useEffect, useRef, useState } from 'react';
import { AppState, ScrollView, StyleSheet, Text, View } from 'react-native';

import { PrimaryButton, SecondaryButton, TextButton } from '@/components/ui/buttons';
import { Chip } from '@/components/ui/chip';
import { CtaBar } from '@/components/ui/cta-bar';
import { InfoBanner } from '@/components/ui/info-banner';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { MASCOT, MASCOT_SIZE } from '@/components/ui/mascot';
import { MascotBubble } from '@/components/ui/mascot-bubble';
import { SelectCard } from '@/components/ui/select-card';
import { TextField } from '@/components/ui/text-field';
import { KeyboardAwareScroll } from '@/components/keyboard-aware-scroll';
import { KeyboardLift } from '@/components/keyboard-lift';
import { useAppDialog } from '@/components/app-dialog';
import { useLatestRef } from '@/hooks/use-latest-ref';
import { useRenderSnapshot } from '@/hooks/use-render-snapshot';
import { useWaitExit } from '@/hooks/use-wait-exit';
import { Screen } from '@/components/ui/screen';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { useAuth } from '@/lib/auth';
import { translate as t } from '@/lib/i18n';
import { logEvent } from '@/lib/analytics';
import { recordScriptFromCocreated, setRecordScript } from '@/lib/practice/record-script';
import { setContinueOrigin } from '@/lib/practice/session-state';
import { loadIntoCurrent, rememberMyRoles } from '@/lib/reading/store';
import { attemptFor, newRequestId, type RequestAttempt } from '@/lib/request-id';
import { runTask } from '@/lib/run-task';
import { cocreateChips } from '@/lib/app-config';
import {
  anyEmotion,
  anySituation,
  CAST_OPTIONS,
  coachSceneFor,
  dailyFromError,
  generateWithWait,
  myRole,
  errorKey,
  FREE_DAILY_LIMIT,
  regenerateLabel,
  REVISION_CHIPS,
  type RevisionChip,
  experienceFor,
  FREE_TEXT_MAX,
  LENGTH_OPTIONS,
  revisionBody,
  revisionChanged,
  summaryLine,
  type ReviseSampleScriptBody,
  type SampleScript,
} from '@/lib/script-cocreate';

const REVISION_LABEL = { shorter: 'Shorter', stronger: 'Stronger', moreMine: 'MoreMine' } as const;

type Step = 'start' | 'failed' | 'emotion' | 'situation' | 'direction' | 'generating' | 'result' | 'edit' | 'saved';

/**
 * 찍을 대사부터 같이 만들기(SOMA-721, 코칭 탭 입구). 감정 → 상황 → 원하는 방향(선택)을 한 화면씩 묻고, 서버가 생성 대본을 만든다.
 * 결과는 대사를 읽기 쉬운 넓은 대본과 아래 「수정하기」·「이 대본으로 확정」 두 버튼이다(pen 「대본 같이 만들기 · 결과」,
 * 10/19 인계본). 확정하면 「내 대본」(리딩)에 저장되고, 「지금 찍을래요」는 이 대본의 장면 정보를 새 연습 장면 칸에 채워 찍는 법 →
 * 카메라 → 새 연습 준비로 간다. 「나중에 찍을게요」는 코칭 탭으로 돌아간다.
 *
 * 수정은 성공한 것만 무료 3번이다(서버가 센다). 다 쓰면 안내만 하고 결제·Pro 화면은 없으며, 다시 만들기는 하루 한도까지 된다. 분량은 추정치라 「약 1분」으로 보인다.
 * 무료 회원이 하루 만들기 한도에 닿으면(SOMA-1210) 실패 화면이 다시 만들기 대신 Pro 안내(from=sample_script)로 잇는다.
 * 만든 대본이 있을 때 「다시 만들기」가 실패하면 실패 화면으로 가지 않고 그 대본을 둔 채 결과 화면에서 알린다(SOMA-1412).
 */
/** 대본 생성 결과를 기다리는 최대 시간과 다시 묻는 간격. */
const GENERATION_WAIT_MS = 180_000;
const GENERATION_POLL_MS = 5_000;

export default function ScriptCocreateScreen() {
  const router = useRouter();
  const firstReadingRef = useLatestRef(useFirstReading());
  const { mode, start } = useLocalSearchParams<{ mode?: string; start?: string }>();
  // 내 대본 올리기에서 「새 대본 만들기」를 이미 고르고 왔으면 처음 고르기(예시/새로)를 건너뛴다(10/25).
  const skipStart = start === 'make';
  const readingMode = mode === 'reading';
  const { profile } = useAuth();
  const { confirm: ask, dialog } = useAppDialog();
  const me = profile.me?.profile ?? null;
  const [step, setStep] = useState<Step>(readingMode && !skipStart ? 'start' : 'emotion');
  const [startChoice, setStartChoice] = useState<'sample' | 'make' | null>(null);
  const [emotion, setEmotion] = useState<string | null>(null);
  const [situation, setSituation] = useState('');
  const [direction, setDirection] = useState('');
  const [characterCount, setCharacterCount] = useState<number>(readingMode ? 2 : 1);
  const [minutes, setMinutes] = useState<number>(1);
  const [script, setScript] = useState<SampleScript | null>(null);
  const [error, setError] = useState<string | null>(null);
  // 첫 만들기가 무료 하루 한도로 막혔는가 — 실패 화면의 제목·버튼이 Pro 안내로 바뀐다.
  const [freeLimited, setFreeLimited] = useState(false);
  const [busy, setBusy] = useState(false);
  const [edit, setEdit] = useState({ text: '', characterCount: 1, minutes: 1 });

  const fail = (e: unknown, revising = false) => {
    const code = e instanceof ApiError ? e.code : undefined;
    // 무료 대본 한도는 여기서 오류 줄로만 알린다(고를 버튼이 없다). 뜬 횟수만 남긴다(11/27).
    if (code === 'free_script_limit') logEvent('free_limit_shown', { kind: 'script', from: 'cocreate' });
    if (code === FREE_DAILY_LIMIT) logEvent('free_limit_shown', { kind: 'sample_script', from: 'cocreate' });
    setError(t(errorKey(code, revising)));
  };

  const generation = useRef<RequestAttempt | null>(null);

  // 만드는 중이거나 실패해 같은 요청으로 이어 물을 것이 있으면 앞의 남은 수를 지킨다. 서버가 주는 수는 그 요청까지 센 것이라,
  // 0이 오면 이미 만들어진 대본을 받을 버튼이 꺼진다.
  const dailyOf = (was: SampleScript, latest: SampleScript) => {
    const { daily_left, free_limited } = generation.current ? was : latest;
    return { daily_left, free_limited };
  };

  const generate = () => {
    setError(null);
    setFreeLimited(false);
    setStep('generating');
    return runTask(async () => {
      const body = {
        experience: experienceFor(me?.experience),
        age: me?.age ?? null,
        gender: me?.gender ?? null,
        goal: me?.goal ?? null,
        emotion,
        situation: situation.trim() || anySituation(),
        direction: direction.trim() || null,
        character_count: characterCount,
        length_minutes: minutes,
      };
      generation.current = attemptFor(generation.current, JSON.stringify(body), newRequestId);
      const { requestId } = generation.current;
      // 프록시가 60초에 먼저 끊겨도 서버는 계속 만든다. 같은 요청 번호로 최대 3분까지 다시 묻는다.
      const made = await generateWithWait(() => api.createSampleScript({ ...body, request_id: requestId }), {
        deadlineMs: GENERATION_WAIT_MS,
        intervalMs: GENERATION_POLL_MS,
      });
      generation.current = null; // 다음 의도적인 생성은 새 요청이다. 실패한 재시도만 같은 id를 쓴다.
      setScript(made);
      setStep('result');
    }, (e) => {
      const code = e instanceof ApiError ? e.code : undefined;
      const daily = dailyFromError(code);
      if (!script) {
        fail(e);
        setFreeLimited(code === FREE_DAILY_LIMIT);
        setStep('failed');
        return;
      }
      // 만든 대본이 있으면 잃지 않게 그 대본이 있는 결과 화면으로 돌아간다. 다른 기기에서 먼저 써 한도에 닿았으면 남은 수를 0으로 맞춘다.
      if (daily) {
        generation.current = null; // 서버가 받지 않은 요청이라 이어 물을 것이 없다.
        setScript({ ...script, ...daily });
      } else {
        fail(e);
      }
      setStep('result');
    });
  };

  // 화면을 연 뒤 도착하는 설정을 다음에 그릴 때 읽는다. 같은 설정에서는 같은 칩 배열이다.
  const chips = useRenderSnapshot(() => step === 'emotion' ? cocreateChips().emotions : cocreateChips().situations);
  // 서버가 준 오늘 남은 수가 0이면 누르기 전에 알리고 다시 만들기를 끈다.
  const dailyDone = script?.daily_left === 0;
  const regenLimited = dailyDone && !!script?.free_limited;
  useEffect(() => {
    if (regenLimited) logEvent('free_limit_shown', { kind: 'sample_script', from: 'cocreate' });
  }, [regenLimited]);

  // Pro 를 사거나 날이 바뀐 뒤 이 화면이나 앱으로 돌아오면 오늘 남은 수만 새로 받는다. 화면의 대본과 고치던 글은 그대로 둔다.
  const refreshDailyRef = useLatestRef(() => {
    if (!script) return;
    api.getSampleScript(script.id).then(
      (latest) => setScript((was) => (was?.id === latest.id ? { ...was, ...dailyOf(was, latest) } : was)),
      () => undefined,
    );
  });
  useFocusEffect(
    useCallback(() => {
      refreshDailyRef.current();
      const subscription = AppState.addEventListener('change', (next) => {
        if (next === 'active') refreshDailyRef.current();
      });
      return () => subscription.remove();
    }, [refreshDailyRef]),
  );

  const openPro = () => {
    logEvent('free_limit_action', { kind: 'sample_script', action: 'pro' });
    router.push({ pathname: '/pro', params: { from: 'sample_script' } });
  };

  const openEdit = () => {
    if (!script) return;
    setError(null);
    setEdit({ text: '', characterCount: script.character_count, minutes: script.length_minutes });
    setStep('edit');
  };

  const runEdit = async (run: () => Promise<void>, onError: (e: unknown) => void | Promise<void> = fail) => {
    setBusy(true);
    setError(null);
    await runTask(run, onError, () => setBusy(false));
  };

  const applyEdit = () => {
    if (!script || !revisionChanged(script, edit)) return;
    return runRevision(revisionBody(script, edit));
  };

  // 수정 칩 — 칩 문구를 그 지시로 보내 고친 대본을 받는다.
  const reviseWithChip = (chip: RevisionChip) => {
    if (!script || busy || script.revisions_left <= 0) return;
    const instruction = t(`scriptCocreate.chip${REVISION_LABEL[chip]}Text`);
    return runRevision({ base_version: script.version, text: instruction });
  };

  const runRevision = (revision: ReviseSampleScriptBody) => {
    if (!script) return;
    const show = (next: SampleScript) => setScript({ ...next, ...dailyOf(script, next) });
    return runEdit(
      async () => {
        show(await api.reviseSampleScript(script.id, revision));
        setStep('result');
      },
      async (error) => {
        // 응답만 잃었을 수 있다. 최신 결과부터 읽고, 자동으로 다시 수정하지 않는다.
        const latest = await api.getSampleScript(script.id).catch(() => null);
        if (!latest) return setError(t('scriptCocreate.errorConflict'));
        show(latest);
        if (latest.version_count > script.version_count || latest.version !== script.version || latest.script_id) setStep('result');
        else fail(error, true);
      },
    );
  };

  const restorePrevious = () => {
    if (!script || script.version <= 1) return;
    return runEdit(async () => {
      const restored = await api.restoreSampleScript(script.id, script.version - 1);
      setScript({ ...restored, ...dailyOf(script, restored) });
    });
  };

  const openReading = async (id: string, fromSave: boolean) => {
    if (!(await loadIntoCurrent(id))) throw new Error('saved_script_not_found');
    // 만든 대본 상세는 대본 탭 바로 위에 하나만 둔다. replace 하면 대본 올리기 화면이 밑에 남는다.
    // 저장 중에 첫 리딩임을 알게 돼도 배역 고르기로 바로 보낸다.
    const to = fromSave && firstReadingRef.current ? FIRST_READING_HREF : '/reading/detail';
    router.dismissTo('/practice?mode=reading');
    router.push(to);
  };

  const confirm = () => {
    if (!script) return;
    return runEdit(async () => {
      const { script_id } = await api.saveSampleScript(script.id);
      // 아직 읽지 않은 대본도 목록과 촬영에 내 배역을 보이고 리딩에서 미리 고를 수 있게 한다.
      await rememberMyRoles(script_id, [myRole(script)]);
      setScript({ ...script, script_id });
      if (readingMode) await openReading(script_id, true);
      else setStep('saved');
    });
  };

  // 만든 대본의 장면을 채우고, 촬영 뒤 새 연습 준비를 연다.
  const recordNow = () => {
    if (!script) return;
    setContinueOrigin({ kind: 'reading', scene: coachSceneFor(script) });
    // 찍는 동안 대사를 볼 수 있게 촬영 화면에 대본 카드를 띄운다.
    setRecordScript(recordScriptFromCocreated(script, myRole(script)));
    router.replace({ pathname: '/record-video', params: { mode: 'ai', next: 'upload' } });
  };

  // 저장한 대본을 리딩 대본 화면으로 연다(리딩 탭 「업로드한 대본」에도 있는 그 대본).
  const openInReading = () => {
    const id = script?.script_id;
    if (id) return runEdit(() => openReading(id, false));
  };

  // 만드는 중에 떠나면 대본을 다시 찾을 수 없어 먼저 묻고, 시작한 탭으로 돌아간다.
  const leaveWaiting = useWaitExit(step === 'generating', readingMode ? '/practice?mode=reading' : '/practice?mode=coaching', () =>
    ask({
      title: t('scriptCocreate.leaveTitle'),
      message: t('scriptCocreate.leaveBody'),
      cancelLabel: t('scriptCocreate.leaveStay'),
      confirmLabel: t('scriptCocreate.leaveGo'),
      destructive: true,
    }),
  );

  const back = () => {
    if (step === 'generating') return leaveWaiting();
    if (step === 'emotion' && readingMode && !skipStart) return setStep('start');
    if (step === 'failed') return setStep('direction');
    if (step === 'situation') return setStep('emotion');
    if (step === 'direction') return setStep('situation');
    if (step === 'edit') return setStep('result');
    router.back();
  };

  return (
    <Screen title={t('scriptCocreate.title')} edges={['top']} back={{ phLabel: 'script_cocreate_back', onPress: back }}>
      {/* 만드는 중에는 iOS 밀기를 끈다. 머리 뒤로·안드로이드 뒤로는 확인창을 띄운다(SOMA-966). */}
      <Stack.Screen options={{ headerShown: false, gestureEnabled: step !== 'generating' }} />
      {step === 'generating' ? (
        <View style={styles.wait}>
          <Image source={MASCOT.reading} style={MASCOT_SIZE.empty} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
          <Text style={styles.waitTitle}>{t('scriptCocreate.generating')}</Text>
          <Text style={styles.waitSub}>{t('scriptCocreate.generatingSub')}</Text>
        </View>
      ) : step === 'result' && script ? (
        <View style={styles.flex}>
          <ScrollView contentContainerStyle={styles.resultBody}>
            {regenLimited ? (
              <>
                <InfoBanner title={t('pro.sampleScriptLimitTitle')} body={t('pro.heroSampleScriptBody')} />
                <SecondaryButton label={t('scriptCocreate.freeLimitPro')} phLabel="script_cocreate_free_limit_pro" onPress={openPro} />
              </>
            ) : null}
            <MascotBubble title={t('scriptCocreate.resultAsk')} guide={t('scriptCocreate.resultGuide')} />
            <ScriptPaper script={script} />
            <View style={styles.chips}>
              {REVISION_CHIPS.map((chip) => (
                <Chip
                  key={chip}
                  size="sm"
                  label={t(`scriptCocreate.chip${REVISION_LABEL[chip]}`)}
                  phLabel="script_cocreate_chip"
                  disabled={busy || script.revisions_left <= 0}
                  onPress={() => void reviseWithChip(chip)}
                />
              ))}
            </View>
            {script.version > 1 ? (
              <TextButton label={t('scriptCocreate.restore')} phLabel="script_cocreate_restore" onPress={restorePrevious} disabled={busy} />
            ) : null}
            {script.revisions_left <= 0 ? <Text style={styles.left}>{t('scriptCocreate.errorRevisionLimit')}</Text> : null}
          </ScrollView>
          <CtaBar>
            {/* 긴 대본 맨 아래에 두면 실패한 줄 모른다 — 누른 버튼 바로 위에 보인다. */}
            {error ? <InlineErrorLine message={error} /> : null}
            {/* 「다시 만들기」는 긴 대본 맨 아래에 있어 스크롤해야 보였다(10/28 폰 확인) — 주 버튼 위 글자 버튼으로 올렸다. */}
            {dailyDone && !regenLimited ? <Text style={styles.left}>{t('scriptCocreate.errorDailyLimit')}</Text> : null}
            <TextButton
              label={regenerateLabel(script)}
              phLabel="script_cocreate_regenerate"
              onPress={() => void generate()}
              disabled={busy || dailyDone}
            />
            <SecondaryButton
              label={t('scriptCocreate.edit')}
              phLabel="script_cocreate_edit"
              onPress={openEdit}
              disabled={busy || script.revisions_left <= 0}
            />
            <PrimaryButton label={t('scriptCocreate.confirm')} phLabel="script_cocreate_confirm" onPress={confirm} loading={busy} loadingLabel={t('scriptCocreate.confirming')} />
          </CtaBar>
        </View>
      ) : step === 'edit' && script ? (
        <KeyboardLift>
          <KeyboardAwareScroll contentContainerStyle={styles.body}>
            <MascotBubble title={t('scriptCocreate.editAsk')} body={t('scriptCocreate.editSub')} />
            <Text style={styles.left}>{t('scriptCocreate.freeLeftOf', { count: script.revisions_left })}</Text>
            <TextField
              value={edit.text}
              onChangeText={(text) => setEdit((was) => ({ ...was, text }))}
              placeholder={t('scriptCocreate.editPlaceholder')}
              maxLength={FREE_TEXT_MAX.revision}
              multiline
              textAlignVertical="top"
              style={styles.area}
              accessibilityLabel={t('scriptCocreate.editAsk')}
            />
            <ChoiceGrid {...CAST} value={edit.characterCount} onPick={(characterCount) => setEdit((was) => ({ ...was, characterCount }))} />
            <ChoiceGrid {...LENGTH} value={edit.minutes} onPick={(minutes) => setEdit((was) => ({ ...was, minutes }))} />
            {error ? <InlineErrorLine message={error} /> : null}
          </KeyboardAwareScroll>
          <CtaBar>
            <PrimaryButton
              label={t('scriptCocreate.applyEdit')}
              phLabel="script_cocreate_apply_edit"
              onPress={applyEdit}
              loading={busy}
              loadingLabel={t('scriptCocreate.revising')}
              disabled={!revisionChanged(script, edit)}
            />
          </CtaBar>
        </KeyboardLift>
      ) : step === 'failed' ? (
        <View style={styles.flex}>
          <View style={styles.fail}>
            <Image source={MASCOT.coach} style={MASCOT_SIZE.xl} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
            <Text style={styles.failTitle}>{t(freeLimited ? 'pro.sampleScriptLimitTitle' : 'scriptCocreate.failTitle')}</Text>
            <Text style={styles.failSub}>{freeLimited ? t('pro.heroSampleScriptBody') : (error ?? t('scriptCocreate.failSub'))}</Text>
          </View>
          <CtaBar>
            <TextButton label={t('scriptCocreate.failOwn')} phLabel="script_cocreate_fail_own" onPress={() => router.dismissTo('/reading/new')} />
            {freeLimited ? (
              <PrimaryButton
                label={t('scriptCocreate.freeLimitPro')}
                phLabel="script_cocreate_free_limit_pro"
                onPress={openPro}
              />
            ) : (
              <PrimaryButton label={t('scriptCocreate.failRetry')} phLabel="script_cocreate_fail_retry" onPress={() => void generate()} />
            )}
          </CtaBar>
        </View>
      ) : step === 'start' ? (
        <View style={styles.flex}>
          <ScrollView contentContainerStyle={styles.body}>
            <MascotBubble title={t('scriptCocreate.startAsk')} guide={t('scriptCocreate.pickNext')} />
            {(['sample', 'make'] as const).map((key) => (
              <SelectCard
                key={key}
                title={t(key === 'sample' ? 'scriptCocreate.startSample' : 'scriptCocreate.startMake')}
                sub={t(key === 'sample' ? 'scriptCocreate.startSampleSub' : 'scriptCocreate.startMakeSub')}
                selected={startChoice === key}
                phLabel={`script_cocreate_start_${key}`}
                onPress={() => setStartChoice(key)}
              />
            ))}
          </ScrollView>
          <CtaBar>
            <PrimaryButton
              label={t('scriptCocreate.next')}
              phLabel="script_cocreate_start_next"
              disabled={!startChoice}
              onPress={() => (startChoice === 'sample' ? router.replace('/reading/sample') : setStep('emotion'))}
            />
          </CtaBar>
        </View>
      ) : step === 'saved' && script ? (
        <View style={styles.flex}>
          {/* 저장한 대본을 그대로 보여 준다 — 찍기 전에 대사를 다시 볼 수 있어야 하고, 어디에 저장됐는지도 알려 준다. */}
          <ScrollView contentContainerStyle={styles.resultBody}>
            <MascotBubble title={t('scriptCocreate.savedTitle')} body={t('scriptCocreate.savedSub')} />
            <ScriptPaper script={script} />
            <TextButton tone="accent" label={t('scriptCocreate.openInReading')} phLabel="script_cocreate_open_reading" onPress={() => void openInReading()} disabled={busy} />
            {error ? <InlineErrorLine message={error} /> : null}
          </ScrollView>
          <CtaBar>
            <TextButton label={t('scriptCocreate.later')} phLabel="script_cocreate_later" onPress={() => router.back()} />
            <PrimaryButton label={t('scriptCocreate.recordNow')} phLabel="script_cocreate_record_now" onPress={recordNow} />
          </CtaBar>
        </View>
      ) : (
        <KeyboardLift>
          {/* 입력 단계는 키보드가 뜨면 아래 버튼까지 키보드 위로 올린다(iOS에서 버튼이 키보드에 가렸다). */}
          <KeyboardAwareScroll contentContainerStyle={styles.body}>
            {step === 'emotion' ? (
              <>
                <MascotBubble title={t('scriptCocreate.emotionAsk')} guide={t('scriptCocreate.pickNext')} />
                <ChoiceGrid options={[...chips, anyEmotion()]} value={emotion} phLabel="script_cocreate_emotion" onPick={setEmotion} />
              </>
            ) : step === 'situation' ? (
              <>
                <MascotBubble title={t('scriptCocreate.situationAsk')} guide={t('scriptCocreate.pickNext')} />
                <ChoiceGrid options={[...chips, anySituation()]} value={situation} phLabel="script_cocreate_situation" onPick={setSituation} />
                {/* 칩에 없는 상황은 직접 쓴다(pen 에는 없는 칸 — 서버가 자유 글을 받으므로 남겨 둔다). */}
                <TextField
                  value={situation}
                  onChangeText={setSituation}
                  placeholder={t('scriptCocreate.situationPlaceholder')}
                  maxLength={FREE_TEXT_MAX.situation}
                  accessibilityLabel={t('scriptCocreate.situationAsk')}
                />
              </>
            ) : (
              <>
                <MascotBubble title={t('scriptCocreate.directionAsk')} guide={t('scriptCocreate.directionSub')} />
                {/* pen P14.3 — 인원 → 바라는 것(큰 칸) → 고른 것 알약 순서. 분량은 pen 에 없지만 서버 값이라 아래에 남긴다. */}
                <ChoiceGrid {...CAST} value={characterCount} onPick={setCharacterCount} />
                {/* 상황 입력과 같은 자리에 둔다. 사이를 감싸면 다음을 눌렀을 때 입력 중인 칸의 초점이 풀린다. */}
                <TextField
                  value={direction}
                  onChangeText={setDirection}
                  placeholder={t('scriptCocreate.directionPlaceholder')}
                  maxLength={FREE_TEXT_MAX.direction}
                  multiline
                  textAlignVertical="top"
                  style={styles.area}
                  accessibilityLabel={t('scriptCocreate.directionAsk')}
                />
                <View style={styles.pills} testID="cocreate-picked">
                  {[emotion, situation.trim()].filter((v): v is string => !!v).map((v) => (
                    <View key={v} style={styles.pill}>
                      <Text style={styles.pillText} numberOfLines={1}>{v}</Text>
                    </View>
                  ))}
                </View>
                <ChoiceGrid {...LENGTH} value={minutes} onPick={setMinutes} />
                {error ? <InlineErrorLine message={error} /> : null}
              </>
            )}
          </KeyboardAwareScroll>
          {step === 'emotion' || step === 'situation' ? (
            <CtaBar>
              <PrimaryButton
                label={t('scriptCocreate.next')}
                phLabel={`script_cocreate_${step}_next`}
                onPress={() => setStep(step === 'emotion' ? 'situation' : 'direction')}
                disabled={step === 'emotion' ? !emotion : !situation.trim()}
              />
            </CtaBar>
          ) : step === 'direction' ? (
            <CtaBar>
              <PrimaryButton label={t('scriptCocreate.generate')} phLabel="script_cocreate_generate" onPress={generate} />
            </CtaBar>
          ) : null}
        </KeyboardLift>
      )}
      {dialog}
    </Screen>
  );
}

// 처음 만들기와 수정이 같은 인원·분량을 쓴다. 고르기만으로는 서버를 부르지 않는다.
const CAST = {
  kind: 'cast', options: CAST_OPTIONS, phLabel: 'script_cocreate_cast',
  label: (count: number) => t(count === 1 ? 'scriptCocreate.castSolo' : 'scriptCocreate.castPair'),
} as const;
const LENGTH = {
  kind: 'length', options: LENGTH_OPTIONS, phLabel: 'script_cocreate_length',
  label: (count: number) => t('scriptCocreate.lengthMinutes', { count }),
} as const;

function ChoiceGrid<T extends string | number>({ options, value, phLabel, onPick, kind = 'grid', label = String }: {
  options: readonly T[];
  value: T | null;
  phLabel: string;
  onPick: (v: T) => void;
  kind?: 'grid' | 'cast' | 'length';
  label?: (option: T) => string;
}) {
  const small = kind === 'length';
  const cast = kind === 'cast';
  const grid = (
    <View style={small ? styles.chips : cast ? styles.castRow : styles.grid}>
      {options.map((item, i) => (
        <Chip
          key={item}
          label={label(item)}
          size={small ? 'sm' : 'md'}
          role="radio"
          selected={value === item}
          phLabel={phLabel}
          onPress={() => onPick(item)}
          style={small ? undefined : [styles.gridBox, cast ? styles.castBox : i === options.length - 1 && options.length % 2 === 1 && styles.gridFull]}
        />
      ))}
    </View>
  );
  if (cast) return (
    <View style={styles.castBlock}>
      <Text style={styles.label}>{t('scriptCocreate.castLabel')}</Text>
      {grid}
    </View>
  );
  if (!small) return grid;
  return (
    <>
      <Text style={styles.label}>{t('scriptCocreate.lengthLabel')}</Text>
      {grid}
      <Text style={styles.hint}>{t('scriptCocreate.lengthHint')}</Text>
    </>
  );
}

/** 결과에서 저장한 뒤에도 찍기 전에 대사를 다시 볼 수 있게 같은 종이를 보여 준다. */
function ScriptPaper({ script }: { script: SampleScript }) {
  const mine = myRole(script);
  return (
    <>
      <Text style={styles.scriptTitle}>{script.title}</Text>
      <Text style={styles.summary}>{summaryLine(script)}</Text>
      {script.note ? <Text style={styles.note}>{script.note}</Text> : null}
      <View style={styles.paper}>
        {script.lines.map((line, i) =>
          line.kind === 'dialogue' ? (
            <View key={i} style={styles.lineRow}>
              <Text style={[styles.speaker, line.character === mine && styles.speakerMine]}>{line.character}</Text>
              <Text style={styles.dialogue}>{line.text}</Text>
            </View>
          ) : (
            <Text key={i} style={styles.direction}>
              {line.kind === 'scene' ? line.text : `(${line.text})`}
            </Text>
          ),
        )}
      </View>
    </>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1, minWidth: 0 },
  wait: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: space[3], paddingHorizontal: space.gutter },
  waitTitle: { ...type.title2, color: palette.text, textAlign: 'center' },
  waitSub: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  fail: { flex: 1, alignItems: 'center', paddingTop: 96, gap: space[3], paddingHorizontal: space.gutter },
  failTitle: { ...type.title1, color: palette.text, textAlign: 'center' },
  failSub: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  body: { paddingTop: space[4], paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[3] },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
  area: { minHeight: 96, paddingTop: space[3], paddingBottom: space[3] },
  label: { ...type.body2Bold, color: palette.textSub, marginTop: space[1] },
  grid: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
  gridBox: { flexBasis: '47%', flexGrow: 1, borderRadius: radius.md, alignItems: 'center' },
  gridFull: { flexBasis: '100%' },
  castBlock: { gap: space[2] },
  castRow: { flexDirection: 'row', gap: space[2] },
  castBox: { flexBasis: 0 },
  pills: { flexDirection: 'row', flexWrap: 'wrap', gap: space[1.5] },
  pill: { maxWidth: '100%', borderRadius: radius.full, paddingVertical: space[1], paddingHorizontal: space[2], backgroundColor: palette.blueSoft },
  pillText: { ...type.micro, color: palette.blueDeep },
  hint: { ...type.caption, color: palette.textMeta },
  resultBody: { paddingTop: space[4], paddingHorizontal: space.gutter, paddingBottom: space[5], gap: space[2] },
  scriptTitle: { ...type.title2, color: palette.text, marginTop: space[2] },
  summary: { ...type.caption, color: palette.textMeta },
  note: { ...type.captionBold, color: palette.blueDeep },
  paper: { marginTop: space[2], gap: space[2], padding: space[4], borderRadius: radius.lg, backgroundColor: palette.bgSubtle },
  lineRow: { flexDirection: 'row', gap: space[3] },
  speaker: { ...type.body2Bold, minWidth: 40, color: palette.text },
  speakerMine: { color: palette.blueDeep },
  dialogue: { ...type.body2, flex: 1, color: palette.text },
  direction: { ...type.caption, color: palette.textMeta },
  left: { ...type.caption, color: palette.textMeta, textAlign: 'center' },
});
