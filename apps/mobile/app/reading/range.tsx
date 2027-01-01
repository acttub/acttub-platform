import Feather from '@expo/vector-icons/Feather';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useEffectEvent, useMemo, useRef, useState } from 'react';
import { AppState, FlatList, Linking, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { useRenderSnapshot } from '@/hooks/use-render-snapshot';
import { runTask } from '@/lib/run-task';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { Image } from 'expo-image';
import { KeyboardAwareScroll } from '@/components/keyboard-aware-scroll';
import { KeyboardLift } from '@/components/keyboard-lift';
import { ReadingNoScript } from '@/components/reading/no-script';
import { PrimaryButton, TextButton } from '@/components/ui/buttons';
import { Checkbox } from '@/components/ui/checkbox';
import { Chip } from '@/components/ui/chip';
import { CtaBar } from '@/components/ui/cta-bar';
import { MASCOT as MASCOT_IMG, MASCOT_SIZE } from '@/components/ui/mascot';
import { useAppDialog } from '@/components/app-dialog';
import { BlueSwitch } from '@/components/ui/list-rows';
import { micPermissionState, requestMicPermission, type MicPermission } from '@/hooks/use-reading-mic';
import { scriptErrorMessage } from '@/lib/reading/script-errors';
import {
  buildStartBody,
  defaultMyCharacterIds,
  indexDialogues,
  fewLines,
  individualCharacters,
  rangeError,
  rangeTitle,
  recentRanges,
  roleLineCount,
  startGate,
  turnRoles,
  type Dialogue,
  type LineRange,
} from '@/lib/reading/session-plan';
import { getCurrent, getCurrentSession, listSessions, startSession, updateCurrent, type MaskMode } from '@/lib/reading/store';
import { setFirstReadingSession } from '@/lib/reading/first-reading';
import { useCloudVoice } from '@/hooks/use-cloud-voice';
import { holdReadingVoice, useLateGenders } from '@/hooks/use-late-genders';
import { sceneName } from '@/lib/reading/scenes';
import { voiceEngineFor } from '@/lib/reading/voice-engine';
import type { ScriptLine, SessionCard } from '@/lib/reading/types';
import { newRequestId } from '@/lib/request-id';
import { relativeDay } from '@/lib/reading/script-cards';
import { translate as t } from '@/lib/i18n';
import { logEvent } from '@/lib/analytics';
import { ADVANCE_MODES, DEFAULT_LISTEN_PREFS, PAUSE_MAX_SEC, PAUSE_MIN_SEC, READING_RATES, clampPause, listenSummary, loadListenPrefs, parsePause, rateLabel, saveListenPrefs, type AdvanceMode, type ListenPrefs, type ListenScope } from '@/lib/reading/listen-prefs';
import { appearances, clampLead, countRoleLines, extendStart } from '@/lib/reading/role-appearances';
import { TextField } from '@/components/ui/text-field';
import { UnderlineTabs } from '@/components/ui/underline-tabs';

/**
 * 새 연습(R8, reading.cast · reading.session). 연습마다 ① 내 배역(여러 명, 나머지는 앱이 읽음) ② 구간(최근 구간 ·
 * 장면으로 찾기 · 대사로 찾기 · 인물) ③ 대사 보기(기기가 대본마다 마지막 값을 기억)를 정하고 "시작"을 누를 때 회차를 한 번
 * 만든다. 방식은 읽어주기 하나이고 녹음은 늘 하므로 마이크 권한이 없으면 시작하지 못한다(R8.7).
 * 회차 상세 「이 구간으로 다시 연습」은 params roles(쉼표로 이은 배역 id)·start·end(줄 id)로 그 배역·구간을 골라 둔다.
 */

type Tab = 'recent' | 'scene' | 'line' | 'role';
// 그릴 때 번역한다 — 언어를 바로 바꿀 수 있게(lib/i18n onLanguageChange).
const TAB_LABEL = {
  recent: 'reading.byRecent',
  scene: 'reading.byScene',
  line: 'reading.byLine',
  role: 'reading.byRole',
} as const;

const NO_LINES: ScriptLine[] = [];
const NO_DIALOGUES: Dialogue[] = [];

const ADVANCE_LABEL = { voice: 'reading.advanceVoice', timed: 'reading.advanceTimed', manual: 'reading.advanceManual' } as const;
const ADVANCE_DESC = { voice: 'reading.advanceVoiceDesc', timed: 'reading.advanceTimedDesc', manual: 'reading.advanceManualDesc' } as const;

// 쉬는 시간은 적는 중에 범위를 검사하고, 앞 대사 수는 적는 즉시 범위에 맞춘다.
// 칸을 떠나면 둘 다 숫자를 범위 안으로 맞추고, 숫자가 아니면 마지막 바른 값으로 되돌린다.
type ReadNumber = (text: string) => number | null;
function numberField(
  value: string,
  setText: (text: string) => void,
  current: number,
  apply: (n: number) => void,
  clamp: ReadNumber,
  parse = clamp,
) {
  return {
    value,
    selectTextOnFocus: true,
    onChangeText(text: string) {
      setText(text);
      const n = parse(text);
      if (n !== null) apply(n);
    },
    onBlur() {
      const n = clamp(value) ?? current;
      setText(String(n));
      if (n !== current) apply(n);
    },
  };
}

function switchRow(label: string, value: boolean, onValueChange: (on: boolean) => void) {
  return (
    <View style={styles.maskRow}>
      <Text style={styles.maskLabel}>{label}</Text>
      <BlueSwitch value={value} onValueChange={onValueChange} accessibilityLabel={label} />
    </View>
  );
}

export default function ReadingRange() {
  const router = useRouter();
  const params = useLocalSearchParams<{ roles?: string; start?: string; end?: string; first?: string; go?: string }>();
  /**
   * 첫 리딩 모드(10/29) — 리딩을 한 번도 끝내지 않은 계정이 대본을 막 넣고 왔다. 「어떤 배역을 읽으실 건가요?」 하나만 묻고
   * 대사 보기·구간은 고르지 않는다(대본 전체를 처음부터, 대사는 다 보인다). 독백이면 배역도 묻지 않고 바로 시작한다.
   */
  const firstMode = params.first === '1';
  /**
   * 대본 전체 보기의 「여기서부터 읽기」(SOMA-1071) — start·end 로 그 줄부터 대본 끝까지를 골라 둔다. 지난 배역이 골라져 있으면
   * [시작]과 같은 길로 한 번 바로 시작하고, 없으면 「대사로 찾기」 탭을 열어 배역만 고르게 한다.
   */
  const goMode = params.go === '1' && !firstMode;
  const { alert, confirm, dialog } = useAppDialog();
  const { askFirstReading, consentSheet } = useCloudVoice();
  const [script, setScript] = useState(getCurrent);
  // 첫 리딩은 목소리 정하기(R3)를 거치지 않는다 — 배역을 고르는 동안 성별을 기다려야 상대역이 맞는 목소리로 읽는다.
  useLateGenders(script, firstMode, setScript);
  const lines = script?.lines ?? NO_LINES;
  const { dialogues, whole, rangeOfLineIds, rangeOfDialogueNos, dialogueCountIn, firstDialogueIn, dialogueNo } =
    useMemo(() => indexDialogues(lines, script?.lineIds ?? []), [lines, script?.lineIds]);
  const scenes = useMemo(
    () =>
      script?.scenes.flatMap((scene) => {
        const range = rangeOfLineIds(scene.start_line_id, scene.end_line_id);
        return range ? [{ ...scene, ...range }] : [];
      }) ?? [],
    [script, rangeOfLineIds],
  );
  // 함께 말하는 줄의 묶음 배역은 칩에 두지 않는다(SOMA-709).
  const cast = useMemo(() => individualCharacters(script?.characters ?? []), [script]);
  const hasHistory = !!script?.lastSession;

  const [selected, setSelected] = useState<string[]>(() =>
    script ? defaultMyCharacterIds({ last_session: script.lastSession, characters: script.characters, rolesParam: params.roles }) : [],
  );
  /** null 이면 아직 고르지 않았다 — 최근 구간의 첫 줄, 없으면 대본 전체. */
  const [picked, setPicked] = useState<LineRange | null>(() => rangeOfLineIds(params.start, params.end));
  const [tab, setTab] = useState<Tab | null>(goMode ? 'line' : null);
  const [picking, setPicking] = useState<'start' | 'end'>('start');
  const [mask, setMask] = useState<MaskMode>(firstMode ? 'none' : (script?.maskMode ?? 'none'));
  /** 회차 목록. null 은 불러오는 중. */
  const [sessions, setSessions] = useState<SessionCard[] | null>(hasHistory ? null : []);
  /** null 은 확인 중. 묻는 건 [시작]을 누를 때다(SOMA-772). */
  const [mic, setMic] = useState<MicPermission | null>(null);
  const [busy, setBusy] = useState(false);
  /** 핸즈프리·읽는 속도(SOMA-952·954) — 이 기기에 남긴 마지막 선택. */
  const [listen, setListen] = useState<ListenPrefs>(DEFAULT_LISTEN_PREFS);
  /** 쉬는 시간 입력칸의 글 — 바른 값일 때만 설정에 넣는다. */
  const [pauseText, setPauseText] = useState(String(DEFAULT_LISTEN_PREFS.pauseSec));
  const pauseInvalid = parsePause(pauseText) === null;
  /** 넘기기·속도·가리기를 편 채인지(SOMA-1290) — 기본은 한 줄 요약으로 접혀 있다. 화면에 들어올 때마다 접힌 채로 시작한다. */
  const [settingsOpen, setSettingsOpen] = useState(false);
  /** 「인물」 탭(SOMA-1117) — 고른 인물(null 이면 내 배역, 없으면 첫 인물)과 「앞에서 N 대사 먼저」의 N·입력칸 글. */
  const [roleChar, setRoleChar] = useState<string | null>(null);
  const [lead, setLead] = useState(0);
  const [leadText, setLeadText] = useState('0');
  useEffect(() => {
    let alive = true;
    void loadListenPrefs().then((p) => {
      if (!alive) return;
      setListen(p);
      setPauseText(String(p.pauseSec));
    });
    return () => {
      alive = false;
    };
  }, []);
  // 회차 시작의 요청 id — 이 화면에서 한 번 정해 재시도에도 같은 회차 하나가 된다.
  const [requestId] = useState(newRequestId());

  useEffect(() => {
    if (!script || !hasHistory) return;
    let alive = true;
    listSessions(script.id)
      .then((list) => alive && setSessions(list))
      .catch(() => alive && setSessions([]));
    return () => {
      alive = false;
    };
  }, [script, hasHistory]);

  // 들어올 때·돌아올 때는 상태만 본다. OS 창은 [시작]을 누를 때 띄우고, 다시 물을 수 없으면 설정으로 보낸다(R8.7, SOMA-772).
  useEffect(() => {
    let alive = true;
    const apply = (state: MicPermission) => alive && setMic(state);
    void micPermissionState().then(apply);
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') void micPermissionState().then(apply);
    });
    return () => {
      alive = false;
      sub.remove();
    };
  }, []);

  const fromSample = script?.source === 'sample';
  const scriptId = script?.id;
  useEffect(() => holdReadingVoice(fromSample, () => voiceEngineFor(scriptId)), [fromSample, scriptId]);

  const recents = useMemo(
    () =>
      recentRanges(sessions ?? []).flatMap((card) => {
        const range = rangeOfDialogueNos(card.range.start_dialogue_no, card.range.end_dialogue_no);
        return range ? [{ card, range }] : [];
      }),
    [sessions, rangeOfDialogueNos],
  );

  const pickedCast = cast.filter((c) => selected.includes(c.id));
  const myRoles = pickedCast.map((c) => c.name);
  // 첫 연습도 전체가 기본이다 — 예전엔 처음 대사 10줄을 짧은 구간으로 골라 뒀는데, 이제 리딩 화면이 10줄씩 끊어 보인다(SOMA-934).
  const range = firstMode ? whole : (picked ?? recents[0]?.range ?? whole);
  const showRecent = hasHistory && (sessions === null || recents.length > 0);
  const tabs: Tab[] = showRecent ? ['recent', 'scene', 'line', 'role'] : ['scene', 'line', 'role'];
  const activeTab = tab && tabs.includes(tab) ? tab : tabs[0];
  const isActive = (r: LineRange) => r.startIndex === range.startIndex && r.endIndex === range.endIndex;
  const dlgIn = dialogueCountIn(range);
  const loadingDefault = !firstMode && picked === null && sessions === null;
  // 내 배역을 하나도 고르지 않으면 「전체 듣기」 — 앱이 모든 대사를 읽는다(1.1.1). 첫 리딩은 지금처럼 배역을 고른다.
  const listenAll = !firstMode && selected.length === 0;
  // 넘김 방식(SOMA-1053)은 상대 대사가 있는 대본에서만 고른다 — 독백은 내 대사뿐이라 쉬기만 하게 된다. 그 밖은 목소리로 넘긴다.
  const canPickAdvance = !firstMode && !listenAll && cast.length > 1;
  // 지문 읽어 주기(SOMA-1117)는 배역을 나눠 읽는 대본에서만 고른다(전체 듣기 포함) — 독백은 지문 멈춤이 없고, 첫 리딩은 배역만 묻는다.
  const canPickDirection = !firstMode && cast.length > 1;
  const advanceMode: AdvanceMode = canPickAdvance ? listen.advanceMode : 'voice';
  const handsFree = advanceMode === 'timed';
  // 전체 듣기·정한 시간 넘김은 마이크를 열지 않는다 — 권한을 묻지 않는다. [다음]으로만 넘기기는 녹음하므로 묻는다.
  const needsMic = !listenAll && !handsFree;
  const gate = startGate({
    roleCount: listenAll ? 1 : selected.length,
    micGranted: needsMic && mic === null ? null : true,
    loading: loadingDefault,
  });
  const updateListen = (next: Partial<ListenPrefs>) =>
    setListen((prev) => {
      const merged = { ...prev, ...next };
      void saveListenPrefs(merged);
      return merged;
    });

  // 0.5~30초. 설정을 접을 때도 칸을 떠난 것과 같이 처리한다(SOMA-1290).
  const pause = numberField(
    pauseText, setPauseText, listen.pauseSec,
    (pauseSec) => updateListen({ pauseSec }), clampPause, parsePause,
  );
  const listenScope: ListenScope = listenAll ? 'listenAll' : canPickAdvance ? 'full' : 'mono';
  const settingsSummary = listenSummary(
    { scope: listenScope, prefs: { ...listen, advanceMode, directionVoice: canPickDirection && listen.directionVoice }, masked: mask !== 'none' },
    t,
  );

  const toggleRole = (id: string) =>
    setSelected((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));

  // 두 단계: 시작 대사 탭 → 끝 대사 탭. 끝이 시작보다 앞이면 뒤바꾼다.
  const pickRange = (r: LineRange) => {
    setPicked(r);
    setPicking('start');
  };
  const pickLine = (i: number) => {
    if (picking === 'end') return pickRange({ startIndex: Math.min(i, range.startIndex), endIndex: Math.max(i, range.startIndex) });
    setPicked({ startIndex: i, endIndex: Math.max(i, range.endIndex) });
    setPicking('end');
  };

  const onStart = async () => {
    if (!script || gate !== 'ready' || busy) return;
    if (!listenAll && rangeError(lines, myRoles, range.startIndex, range.endIndex)) {
      void alert({ title: t('reading.startFailed'), message: t('reading.errorEmptyRange') });
      return;
    }
    if (needsMic && mic !== 'granted') {
      setBusy(true);
      const asked = await requestMicPermission().finally(() => setBusy(false));
      if (asked === 'blocked') {
        setMic('blocked');
        if (await confirm({ title: t('reading.micBlockedTitle'), message: t('reading.micBlockedBody'), confirmLabel: t('reading.micOpenSettings') })) {
          void Linking.openSettings();
        }
        return;
      }
      if (asked !== 'granted') return;
      setMic('granted');
    }
    setBusy(true);
    await runTask(
      async () => {
        // 무료 배우의 대본 첫 리딩이면 시작 전에 고품질 목소리 동의를 한 번 받는다(SOMA-917). 거절해도 기기 목소리로 그대로 시작한다.
        await askFirstReading(script.id);
        await startSession(
          script.id,
          buildStartBody({
            requestId,
            myCharacterIds: selected,
            startLineId: script.lineIds[range.startIndex],
            endLineId: script.lineIds[range.endIndex],
            // 전체 듣기·정한 시간 넘김은 말하지 않으니 녹음도 하지 않는다. [다음]으로만 넘기기는 녹음·받아쓰기를 하고 버튼만 기다린다.
            advance: listenAll || advanceMode === 'manual' ? 'manual' : handsFree ? 'timed' : 'silence',
            record: needsMic,
          }),
        );
        logEvent('reading_listen_options', { listen_all: listenAll, hands_free: handsFree, rate: listen.rate, pause_sec: handsFree ? listen.pauseSec : 0 });
        // 고른 넘김 방식(SOMA-1053) — 전체 듣기는 내 차례가 없어 남기지 않는다.
        if (!listenAll) logEvent('reading_advance_mode', { mode: advanceMode });
        await updateCurrent({ maskMode: mask });
        setFirstReadingSession(firstMode ? (getCurrentSession()?.id ?? null) : null);
        router.replace('/reading/play');
      },
      (e) => {
        const code = (e as { code?: string })?.code;
        const message =
          code === 'empty_range'
            ? t('reading.errorEmptyRange')
            : code === 'invalid_characters'
              ? t('reading.errorCastInvalid')
              : scriptErrorMessage(e);
        void alert({ title: t('reading.startFailed'), message });
      },
      () => setBusy(false),
    );
  };

  // eslint-disable-next-line acttub/device-date -- 회차를 한 시각을 기기 시계로 적는 relativeDay와 같은 기준이다.
  const today = useRenderSnapshot(() => new Date().setHours(0, 0, 0, 0));
  // 첫 리딩 모드의 독백은 고를 배역이 없다 — 마이크 상태를 안 뒤 한 번 바로 시작한다(권한 창·고품질 목소리 동의는 그대로 뜬다).
  const autoStart = useEffectEvent(onStart);
  const autoStarted = useRef(false);
  // 「여기서부터 읽기」(SOMA-1071)도 마이크 상태를 안 뒤 한 번만 시작한다 — 들어올 때 배역·구간이 다 골라져 있었을 때만(들어와서
  // 배역을 고르면 [시작]을 누르게 둔다). 권한·동의·구간 확인은 onStart 그대로다.
  const [goReady] = useState(() => goMode && picked !== null && selected.length > 0);
  const automatic = (firstMode && cast.length === 1) || goReady;
  useEffect(() => {
    if (!automatic || mic === null || autoStarted.current) return;
    autoStarted.current = true;
    void autoStart();
  }, [automatic, mic]);

  if (!script) return <ReadingNoScript />;

  // 내 차례로 읽는 배역 — 고른 배역과 그 배역이 든 함께 말하는 줄의 묶음 배역(play 와 같은 turnRoles, SOMA-709·785).
  const myTurnRoles = turnRoles(script.characters, pickedCast.map((c) => c.id));
  // 고른 배역의 대사가 구간 안에 거의 없으면 처음 안내 대신 알린다 — 시작은 막지 않는다(SOMA-709).
  const few = fewLines(lines, myTurnRoles, range.startIndex, range.endIndex);
  const mono = cast.length === 1;
  const firstRun = !hasHistory;
  const micAsk = needsMic && mic !== 'granted';
  const mainLabel = busy
    ? t('reading.startingSession')
    : firstMode
      ? t('reading.firstPickStart')
      : gate === 'pickRole'
      ? t('reading.startNeedsRole')
      : listenAll
        ? t('reading.startListenAll', { count: dlgIn })
      : micAsk
        ? t('reading.startWithMic')
        : t('reading.startSession', { count: dlgIn });
  // 첫 리딩의 배역 카드는 여러 개를 고른다. 구간은 하나만 고르고 최근 구간만 한 줄에 그린다.
  const renderCard = (key: string, title: string, sub: string, target: LineRange | 'role', layout: 'recent' | 'card' = 'card') => {
    const recent = layout === 'recent';
    const role = target === 'role';
    const on = role ? selected.includes(key) : isActive(target);
    return (
      <Pressable
        key={key}
        ph-label={role ? 'reading_first_role' : recent ? 'reading_range_recent' : 'reading_range_card'}
        style={recent ? [styles.recentRow, on && styles.recentRowOn] : [styles.card, on && styles.cardOn]}
        onPress={() => role ? toggleRole(key) : pickRange(target)}
        accessibilityRole={role ? 'checkbox' : 'radio'}
        accessibilityState={{ checked: on }}>
        {recent ? (
          <>
            <Text style={[styles.recentTitle, on && styles.titleOn]} numberOfLines={1}>{title}</Text>
            <Text style={styles.recentMeta} numberOfLines={1}>{sub}</Text>
          </>
        ) : (
          <View style={styles.rowBody}>
            <Text style={[styles.cardTitle, on && styles.titleOn]}>{title}</Text>
            <Text style={styles.cardSub} numberOfLines={1}>{sub}</Text>
          </View>
        )}
        {on && <Checkbox checked />}
      </Pressable>
    );
  };
  // 「인물」 탭(SOMA-1117) — 장면마다 그 인물의 첫 대사~마지막 대사를 카드 하나로. 「앞에서 N 대사 먼저」만큼 시작을 당긴다.
  const roleCast = cast.filter((c) => roleLineCount(c, lines, script.characters) > 0);
  const roleId = roleCast.find((c) => c.id === roleChar)?.id ?? roleCast.find((c) => selected.includes(c.id))?.id ?? roleCast[0]?.id;
  // 내 배역은 여러 명을 고르고, 인물별 구간은 한 명만 고른다.
  const roleChips = (role: 'checkbox' | 'radio') => {
    const mine = role === 'checkbox';
    return (
      <View style={styles.bleed}>
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.chipRow}>
          {(mine ? cast : roleCast).map((c) => (
            <Chip
              key={c.id}
              label={c.name}
              count={mine && !mono ? roleLineCount(c, lines, script.characters) : undefined}
              role={role}
              selected={mine ? selected.includes(c.id) : c.id === roleId}
              onPress={() => mine ? toggleRole(c.id) : setRoleChar(c.id)}
            />
          ))}
        </ScrollView>
      </View>
    );
  };
  const roleSpots = activeTab === 'role' && roleId ? appearances(lines, scenes, roleId, script.characters) : [];
  const spotRange = (spot: LineRange, n: number): LineRange => ({ startIndex: extendStart(lines, spot.startIndex, n), endIndex: spot.endIndex });
  // 고른 카드가 있으면 N 을 바꿀 때 그 카드의 시작도 같이 옮긴다.
  const applyLead = (next: number) => {
    if (next === lead) return;
    const hit = roleSpots.find((spot) => isActive(spotRange(spot, lead)));
    setLead(next);
    if (hit) pickRange(spotRange(hit, next));
  };
  // 「40」을 적고 곧바로 시작해도 앞에서 10대사까지만 읽는다.
  const leadField = numberField(leadText, setLeadText, lead, applyLead, clampLead);
  const roleCards = !roleId ? [] : roleSpots.map((spot) => {
    const r = spotRange(spot, lead);
    const sub = t(r.startIndex === r.endIndex ? 'reading.roleAppearanceSubOne' : 'reading.roleAppearanceSub', {
      start: dialogueNo(r.startIndex) ?? 0,
      end: dialogueNo(r.endIndex) ?? 0,
      count: countRoleLines(lines, r, roleId, script.characters),
    });
    return renderCard(`role${roleId}-${spot.startIndex}`, spot.scene ? sceneName(spot.scene, t) : t('reading.rangeAll'), sub, r);
  });
  const wholeCard = renderCard('whole', t('reading.rangeAll'), t('reading.dialogueCount', { count: dialogueCountIn(whole) }), whole);
  const sceneCards = activeTab === 'scene' && scenes.map((sc) => {
    const first = firstDialogueIn(sc);
    const sub = `${t('reading.dialogueCount', { count: dialogueCountIn(sc) })}${first ? ` · ${first.role} ${first.text}` : ''}`;
    return renderCard(`scene${sc.no}`, sceneName(sc, t), sub, sc);
  });

  return (
    <View style={styles.root}>
      {/* 숫자 칸(쉬는 시간·앞에서 N 대사)이 숫자판에 가리지 않게 한다. 바깥을 처음 누르면 숫자판만 닫는다 — 탭·칩이 바로 눌리면
          칸이 먼저 사라져 onBlur 가 넣은 값을 고치지 못한다. */}
      <KeyboardLift>
      {/* 「대사로 찾기」의 대사는 수천 줄일 수 있어 보이는 줄만 그린다. 나머지는 모두 목록 위(ListHeader)와 아래(ListFooter)다. */}
      <FlatList
        testID="reading-range-scroll"
        keyboardShouldPersistTaps="never"
        contentContainerStyle={styles.content}
        renderScrollComponent={(props) => <KeyboardAwareScroll {...props} />}
        removeClippedSubviews={false}
        data={activeTab === 'line' && !mono && !firstMode ? dialogues : NO_DIALOGUES}
        keyExtractor={({ i }) => String(i)}
        renderItem={({ item: { l, i } }) => {
          const inside = i >= range.startIndex && i <= range.endIndex;
          const start = i === range.startIndex;
          return (
            <Pressable ph-label="reading_range_line" style={[styles.lineRow, inside && styles.lineRowIn]} onPress={() => pickLine(i)} accessibilityRole="button">
              <Text style={styles.lineRole} numberOfLines={1}>{l.role}</Text>
              <Text style={styles.lineText} numberOfLines={1}>{l.text}</Text>
              {(start || i === range.endIndex) && (
                <View style={start ? styles.tag : [styles.tag, styles.tagEnd]}>
                  <Text style={styles.tagText}>{t(start ? 'reading.pickTagStart' : 'reading.pickTagEnd')}</Text>
                </View>
              )}
            </Pressable>
          );
        }}
        ListHeaderComponent={
        <View style={styles.stack}>
        {/* pen R8.3~R8.6 — 마스코트 + 큰 제목, 「내 배역」 알약, 대사 보기 칩, 「구간」 탭(최근 연습·추천 / 장면으로 찾기 / 대사로 찾기). */}
        <View style={styles.mascotRow}>
          <Image source={MASCOT_IMG.reading} style={MASCOT_SIZE.sm} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
          <View style={styles.bubble}>
            <Text style={styles.title}>{t(firstMode ? 'reading.firstPickTitle' : 'reading.rangeHeading')}</Text>
            <Text style={styles.sub}>{firstMode ? t('reading.firstPickSub') : firstRun && micAsk ? t('reading.rangeFirstGuide') : `${script.title} · ${t('reading.dialogueCount', { count: script.dialogueCount })}`}</Text>
          </View>
        </View>

        {firstMode ? (
          <>
          {/* 첫 리딩 — 대본을 먼저 보여 주고 그 아래에서 배역을 고른다(11/2 우영: 대본을 보면서 골라야 한다). 고른 배역의 대사는 진하게 보인다. */}
          <View style={styles.preview} accessibilityLabel={t('reading.firstPreviewA11y')}>
            <PreviewLines lines={lines} mine={myRoles} />
          </View>
          <Text style={styles.section}>{t('reading.firstPickBelow')}</Text>
          <View style={styles.list}>
            {cast.map((c) => {
              const sub = t('reading.dialogueCount', { count: roleLineCount(c, lines, script.characters) });
              return renderCard(c.id, c.name, sub, 'role');
            })}
          </View>
          </>
        ) : (
          <>
        <Text style={styles.section}>{t('reading.myRolesLabel')}</Text>
        {/* pen R8.6 「칩 줄」 — 배역이 많으면 옆으로 민다. */}
        {roleChips('checkbox')}
        {/* 대사가 한 줄뿐인 대본은 한 번에 읽게 된다 — 나눠 읽는 길을 같은 안내 자리에 알린다(SOMA-727, 팝업 없음). */}
        <Text style={styles.hint}>
          {listenAll && !mono
            ? t('reading.listenAllNote')
            : dialogues.length === 1
            ? t('reading.rangeSingleLineNote')
            : mono
              ? t('reading.monologueCard', { count: script.dialogueCount })
              : t('reading.rangeMultiNote')}
        </Text>

        {/* 넘기기·속도·가리기(SOMA-1290, 우영 디자인 결정) — 기본은 지금 값을 한 줄로 접어 두고 [바꾸기]로 같은 자리에서 편다.
            시트·팝업 없이 펴고 [접기]로 다시 접는다. 고를 수 있는 것만 요약한다(전체 듣기는 속도, 독백은 가리기·속도).
            글씨가 커지거나 화면이 좁으면 요약 글이 줄바꿈되고 버튼은 다음 줄로 내려간다. */}
        <View style={styles.settingsBox}>
          <View style={styles.summaryRow}>
            <Text style={styles.summaryText}>{settingsSummary}</Text>
            <TextButton
              label={t(settingsOpen ? 'reading.settingsCollapse' : 'reading.settingsChange')}
              accessibilityLabel={settingsOpen ? undefined : t('reading.settingsChangeA11y', { summary: settingsSummary })}
              tone="accent"
              phLabel={settingsOpen ? 'reading_settings_collapse' : 'reading_settings_change'}
              onPress={() => {
                if (settingsOpen) pause.onBlur();
                setSettingsOpen(!settingsOpen);
              }}
            />
          </View>
          {settingsOpen && (
            <>
            {/* 가리기는 「내 대사 가리기」 스위치 하나다(UX 가이드 10절 리딩, 10/23). 칩 셋이 오른쪽에서 잘렸다(10/28 폰 확인).
                「모두 가리기」는 리딩 화면의 눈 버튼으로 바꿀 수 있다. */}
            {!listenAll && switchRow(t('reading.maskMineSwitch'), mask !== 'none', (on) => setMask(on ? 'mine' : 'none'))}
            {/* 내 차례 넘기기(SOMA-1053) — 예전 「자동 넘김」 스위치(SOMA-954)는 끄면 목소리로 넘겨서 「껐는데 넘어간다」로 읽혔다.
                셋 중 하나를 칩으로 고르고 고른 것의 설명만 한 줄 보인다. 팝업·시트 없이 같은 자리. */}
            {canPickAdvance && (
              <View style={styles.advanceBox}>
                <Text style={styles.maskLabel}>{t('reading.advanceLabel')}</Text>
                <View style={styles.advanceRow}>
                  {ADVANCE_MODES.map((m) => (
                    <Chip
                      key={m}
                      size="sm"
                      label={t(ADVANCE_LABEL[m])}
                      role="radio"
                      selected={advanceMode === m}
                      onPress={() => updateListen({ advanceMode: m })}
                    />
                  ))}
                </View>
                <Text style={styles.hint}>{t(ADVANCE_DESC[advanceMode])}</Text>
              </View>
            )}
            {/* 정한 시간 쉬고 넘기기면 쉬는 시간을 적는다(기본 2초, 0.5~30초, 11/1 사용자 결정: 버튼 말고 입력). */}
            {handsFree && (
              <View style={styles.maskRow}>
                <Text style={styles.maskLabel}>{t('reading.pauseLabel')}</Text>
                <View style={styles.pauseInput}>
                  <TextField
                    {...pause}
                    keyboardType="decimal-pad"
                    maxLength={4}
                    accessibilityLabel={t('reading.pauseLabel')}
                    // 아래 안내 줄은 키보드에 가려진다 — 틀린 값이면 칸 테두리부터 빨갛게(11/1 폰 확인).
                    style={[styles.pauseField, pauseInvalid && styles.pauseFieldError]}
                  />
                  <Text style={styles.maskLabel}>{t('reading.pauseUnit')}</Text>
                </View>
              </View>
            )}
            {handsFree && pauseInvalid && <Text style={styles.hint}>{t('reading.pauseRange', { min: PAUSE_MIN_SEC, max: PAUSE_MAX_SEC })}</Text>}
            {/* 읽는 속도(SOMA-952) — 앱이 읽는 모든 목소리에 같이 든다. */}
            <View style={styles.maskRow}>
              <Text style={styles.maskLabel}>{t('reading.rateLabel')}</Text>
              <View style={styles.rateRow}>
                {READING_RATES.map((r) => {
                  const label = t('reading.rateValue', { rate: rateLabel(r) });
                  return (
                    <Chip
                      key={r}
                      size="sm"
                      style={styles.rateChip}
                      label={label}
                      accessibilityLabel={t('reading.rateA11y', { rate: label })}
                      role="radio"
                      selected={listen.rate === r}
                      onPress={() => updateListen({ rate: r })}
                    />
                  );
                })}
              </View>
            </View>
            {/* 지문 읽어 주기(SOMA-1117) — 지문 멈춤 카드의 지문을 기기 목소리로 읽고 다 읽으면 넘긴다. 기본은 끔. */}
            {canPickDirection && (
              <>
                {switchRow(t('reading.directionVoiceSwitch'), listen.directionVoice, (directionVoice) => updateListen({ directionVoice }))}
                <Text style={styles.hint}>{t('reading.directionVoiceDesc')}</Text>
              </>
            )}
            </>
          )}
        </View>

        <Text style={[styles.section, styles.sectionRange]}>{t('reading.rangeSection')}</Text>
        {mono ? (
          <View style={styles.list}>{wholeCard}</View>
        ) : (
          <>
            <UnderlineTabs tabs={tabs.map((k) => ({ key: k, label: t(TAB_LABEL[k]) }))} value={activeTab} onChange={setTab} />

            {activeTab === 'recent' && (
              <View style={styles.list}>
                {recents.map(({ card, range: r }) =>
                  renderCard(
                    `recent${card.id}`,
                    rangeTitle(card.range_name, t),
                    t('reading.recentMeta', {
                      count: dialogueCountIn(r),
                      session: `${t('reading.sessionOrdinal', { n: card.ordinal })} · ${relativeDay(card.started_at, today)}`,
                    }),
                    r,
                    'recent',
                  ),
                )}
                {!recents.some((x) => x.range.startIndex === whole.startIndex && x.range.endIndex === whole.endIndex) && wholeCard}
              </View>
            )}
            {activeTab === 'scene' && <View style={styles.list}>{scenes.length > 0 ? sceneCards : wholeCard}</View>}
            {activeTab === 'role' && (
              <View style={styles.list}>
                {roleChips('radio')}
                {roleCards.length > 0 ? roleCards : <Text style={styles.hint}>{t('reading.roleAppearanceEmpty')}</Text>}
                {roleCards.length > 0 && (
                  <View style={styles.leadRow}>
                    <Text style={styles.maskLabel}>{t('reading.roleLeadBefore')}</Text>
                    <TextField
                      {...leadField}
                      keyboardType="number-pad"
                      maxLength={2}
                      accessibilityLabel={t('reading.roleLeadA11y')}
                      style={styles.pauseField}
                    />
                    <Text style={styles.maskLabel}>{t('reading.roleLeadAfter')}</Text>
                  </View>
                )}
              </View>
            )}
            {activeTab === 'line' && (
              <View style={styles.list}>
                <View style={styles.pickBar}>
                  <Text style={styles.pickText}>{picking === 'start' ? t('reading.pickStart') : t('reading.pickEnd')}</Text>
                  <Pressable onPress={() => pickRange(whole)} hitSlop={8}>
                    <Text style={styles.pickReset}>{t('reading.pickAll')}</Text>
                  </Pressable>
                </View>
              </View>
            )}
          </>
        )}
          </>
        )}
        </View>
        }
        ListFooterComponent={
          firstMode ? undefined : (
            <>
              {few !== null && (
                <View style={styles.fewRow}>
                  <Feather name="info" size={16} color={palette.amber} />
                  <Text style={styles.fewText}>{t('reading.rangeFewShort', { roles: myRoles.join(', '), count: few })}</Text>
                </View>
              )}

              {firstRun && micAsk && (
                <View style={styles.howBox}>
                  <Text style={styles.howTitle}>{t('reading.howTitle')}</Text>
                  {(['reading.how1', 'reading.how2', 'reading.how3'] as const).map((k) => (
                    <View key={k} style={styles.howRow}>
                      <View style={styles.howDot} />
                      <Text style={styles.howText}>{t(k)}</Text>
                    </View>
                  ))}
                </View>
              )}
            </>
          )
        }
      />

      <CtaBar>
        {needsMic && mic === 'blocked' && (
          <View style={styles.micBox}>
            <Feather name="mic-off" size={20} color={palette.amber} />
            <View style={styles.rowBody}>
              <Text style={styles.micTitle}>{t('reading.micNeededTitle')}</Text>
              <Text style={styles.micBody}>{t('reading.micNeededBody')}</Text>
            </View>
            <Pressable onPress={() => void Linking.openSettings()} hitSlop={8}>
              <Text style={styles.micLink}>{t('reading.micOpenSettings')}</Text>
            </Pressable>
          </View>
        )}
        {/* 쉬는 시간이 범위 밖이면 칸만 빨갛고 이전 값으로 시작되던 것을 막는다(1.2.0 QA 12/1, QA 체크리스트 4번). */}
        <PrimaryButton label={mainLabel} onPress={() => void onStart()} disabled={gate !== 'ready' || busy || (handsFree && pauseInvalid)} />
      </CtaBar>
      </KeyboardLift>
      {dialog}
      {consentSheet}
    </View>
  );
}

/** 한 번에 더 그리는 미리 보기 줄 수. */
const PREVIEW_STEP = 40;

/** 첫 리딩의 대본 미리 보기. 바깥도 세로로 미는 화면이라 목록 부품을 겹치지 않고, 끝에 가까워지면 다음 줄을 더 그린다. */
function PreviewLines({ lines, mine }: { lines: ScriptLine[]; mine: string[] }) {
  const [shown, setShown] = useState(PREVIEW_STEP);
  return (
    <ScrollView
      nestedScrollEnabled
      style={styles.previewScroll}
      contentContainerStyle={styles.previewBody}
      scrollEventThrottle={100}
      onScroll={({ nativeEvent: { contentOffset, contentSize, layoutMeasurement } }) => {
        if (shown < lines.length && contentOffset.y + layoutMeasurement.height * 3 > contentSize.height) setShown(shown + PREVIEW_STEP);
      }}>
      {lines.slice(0, shown).map((l, i) => {
        if (l.type !== 'dialogue') {
          return (
            <Text key={i} style={l.type === 'scene' ? styles.previewScene : styles.previewDirection}>
              {l.text}
            </Text>
          );
        }
        const on = mine.includes(l.role);
        return (
          <View key={i} style={styles.previewLine}>
            <Text style={[styles.previewRole, on && styles.previewRoleOn]}>{l.role}</Text>
            <Text style={[styles.previewText, on && styles.previewTextOn]}>{l.text}</Text>
          </View>
        );
      })}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  content: { paddingHorizontal: space.gutter, paddingTop: space[4], paddingBottom: space[6] },
  stack: { gap: space[3] },
  mascotRow: { flexDirection: 'row', alignItems: 'center', gap: space[3] },
  bubble: { flex: 1, gap: space[1] },
  title: { ...type.title2, color: palette.text },
  sub: { ...type.caption, color: palette.textMeta },
  section: { ...type.body2Bold, color: palette.textSub, marginTop: space[2] },
  sectionRange: { marginTop: space[2] },
  hint: { ...type.caption, color: palette.textMeta },
  bleed: { marginHorizontal: -space.gutter },
  settingsBox: { gap: space[1], borderColor: palette.border, borderWidth: 1, borderRadius: radius.lg, paddingHorizontal: space[4], paddingVertical: space[2] },
  summaryRow: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', columnGap: space[2], minHeight: 48 },
  summaryText: { flexShrink: 1, flexGrow: 1, ...type.body2, color: palette.textSub },
  maskRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', minHeight: 48 },
  maskLabel: { ...type.body1, color: palette.text },
  rateRow: { flexDirection: 'row', gap: space[1.5] },
  advanceBox: { gap: space[2], paddingVertical: space[1] },
  advanceRow: { flexDirection: 'row', flexWrap: 'wrap', gap: space[1.5] },
  pauseInput: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  leadRow: { flexDirection: 'row', alignItems: 'center', gap: space[2], minHeight: 48 },
  pauseField: { width: 72, minHeight: 40, textAlign: 'center' },
  pauseFieldError: { borderWidth: 1.5, borderColor: palette.danger },
  rateChip: { minWidth: 48, alignItems: 'center' },
  chipRow: { gap: space[2], paddingHorizontal: space.gutter },
  list: { gap: space[3] },
  preview: { borderRadius: radius.lg, backgroundColor: palette.bgSoft, overflow: 'hidden' },
  previewScroll: { maxHeight: 320 },
  previewBody: { padding: space[4], gap: space[3] },
  previewScene: { ...type.captionBold, color: palette.textMeta },
  previewDirection: { ...type.caption, color: palette.textMeta, fontStyle: 'italic' },
  previewLine: { gap: 2 },
  previewRole: { ...type.captionBold, color: palette.textSub },
  previewRoleOn: { color: palette.blueDeep },
  previewText: { ...type.body2, color: palette.textSub },
  previewTextOn: { ...type.body2Bold, color: palette.text },
  card: { flexDirection: 'row', alignItems: 'center', gap: space[2], backgroundColor: palette.bg, borderColor: palette.border, borderWidth: 1, borderRadius: radius.lg, padding: space[4] },
  cardOn: { backgroundColor: palette.blueSoft, borderColor: palette.blue, borderWidth: 1.5, padding: space[4] - 0.5 },
  rowBody: { flex: 1, gap: space[1] },
  cardTitle: { ...type.body1Bold, color: palette.text },
  titleOn: { color: palette.blueDeep },
  cardSub: { ...type.caption, color: palette.textMeta },
  recentRow: { flexDirection: 'row', alignItems: 'center', gap: space[2], backgroundColor: palette.bg, borderColor: palette.border, borderWidth: 1, borderRadius: radius.lg, padding: space[4] },
  recentRowOn: { backgroundColor: palette.blueSoft, borderColor: palette.blue, borderWidth: 1.5, padding: space[4] - 0.5 },
  recentTitle: { flex: 1, ...type.body1Bold, color: palette.text },
  recentMeta: { ...type.caption, color: palette.textMeta },
  pickBar: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', backgroundColor: palette.blueSoft, borderRadius: radius.md, paddingHorizontal: space[3], paddingVertical: space[2] },
  pickText: { ...type.captionBold, color: palette.blueDeep },
  pickReset: { ...type.body2Bold, color: palette.textSub },
  lineRow: { marginTop: space[3], flexDirection: 'row', alignItems: 'center', gap: space[3], backgroundColor: palette.bg, borderColor: palette.border, borderWidth: 1, borderRadius: radius.md, paddingVertical: space[3], paddingHorizontal: space[4] },
  lineRowIn: { backgroundColor: palette.blueSoft, borderColor: palette.blue },
  lineRole: { ...type.body2Bold, color: palette.text, width: 44 },
  lineText: { flex: 1, ...type.caption, color: palette.textMeta },
  tag: { backgroundColor: palette.blue, borderRadius: radius.full, paddingHorizontal: space[2], paddingVertical: 2 },
  tagEnd: { backgroundColor: palette.textSub },
  tagText: { ...type.micro, color: palette.onAccent },
  fewRow: { marginTop: space[3], flexDirection: 'row', alignItems: 'center', gap: space[2], backgroundColor: palette.amberSoft, borderRadius: radius.md, padding: space[4] },
  fewText: { flex: 1, ...type.captionBold, color: palette.amber },
  howBox: { gap: space[2], marginTop: space[5], backgroundColor: palette.bgSubtle, borderRadius: radius.lg, padding: space[4] },
  howTitle: { ...type.body2Bold, color: palette.text },
  howRow: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  howDot: { width: 6, height: 6, borderRadius: radius.full, backgroundColor: palette.blue },
  howText: { flex: 1, ...type.body2, color: palette.textSub },
  micBox: { flexDirection: 'row', alignItems: 'center', gap: space[3], backgroundColor: palette.amberSoft, borderRadius: radius.lg, padding: space[4] },
  micTitle: { ...type.body2Bold, color: palette.amber },
  micBody: { ...type.caption, color: palette.amber },
  micLink: { ...type.body2Bold, color: palette.blueDeep },
});
