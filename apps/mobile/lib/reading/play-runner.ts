import { AppState, Platform } from 'react-native';

import type { MicHandle } from '@/hooks/use-reading-mic';
import type { SttHandle } from '@/hooks/use-reading-stt';
import { deleteDeviceFile } from '@/lib/account-files';
import { logEvent } from '@/lib/analytics';
import { markFirstUseDone } from '@/lib/practice/first-use-graduation';
import { logAdvance } from '@/lib/reading/advance-log';
import { synthesizeCloudSpeech } from '@/lib/reading/cloud-voice-runtime';
import { completionSaveOf } from '@/lib/reading/completion-saves';
import { BEAT_MIN_MS, beatSpeechText, beatSpeechTimeoutMs } from '@/lib/reading/direction-beat';
import { markReadingFinished } from '@/lib/reading/first-reading';
import { startReadingAudio } from '@/lib/reading/ios-audio-restore';
import { guessLanguage, lineLanguage, speechLocaleFor } from '@/lib/reading/line-language';
import { pauseMsFor, type ListenPrefs } from '@/lib/reading/listen-prefs';
import { isMonologue, pieceLine } from '@/lib/reading/monologue';
import { preparePartnerVoice, readPartnerTurn, speechLinesOf, type PartnerVoice, type VoicePrompts, type VoiceSetup } from '@/lib/reading/partner-voice';
import { beatLines, createPlay, nextPlay, type Effect, type PlayEvent, type PlayState, type TurnTimer } from '@/lib/reading/play-state';
import { closeProgressQueue, openProgressQueue, trackLeavingSave, type ProgressQueue } from '@/lib/reading/progress-queue';
import { contentTypeFor, nextAttemptNo, transcriptFields } from '@/lib/reading/recording-plan';
import { enqueueLineRecording, recordingAttempts } from '@/lib/reading/recording-runner';
import { turnRoles } from '@/lib/reading/session-plan';
import { reportCompletion } from '@/lib/reading/session-results';
import { createRun, discardOnExit, resumeRun } from '@/lib/reading/session-run';
import { deleteSession, fetchSession, saveProgress, setLastRunReview, type SavedScript } from '@/lib/reading/store';
import { aheadWindow } from '@/lib/reading/tts/ahead-window';
import { speakWithDevice, stopDeviceVoice } from '@/lib/reading/tts/device-voice';
import * as tts from '@/lib/reading/tts/engine';
import { readingPlaybackRate, setReadingPlaybackRate } from '@/lib/reading/tts/playback-rate';
import { MIC_STOP_MAX_MS, settleWithin, STT_FINISH_MAX_MS } from '@/lib/reading/turn-close';
import type { DialogueLine, SessionDetail } from '@/lib/reading/types';
import type { VadEvent } from '@/lib/reading/vad';
import { newRequestId } from '@/lib/request-id';
import { onAudioInterrupted } from '@/modules/audio-interruption';

/** 읽는 동안 진행을 서버에 보내는 간격. 그사이 앱이 갑자기 꺼지면 이만큼 앞의 줄에서 이어진다. */
const PROGRESS_HOLD_MS = 15_000;

/**
 * 리딩 한 회차의 실행기(R9, reading.session). play-state 가 정한 일을 마이크·받아쓰기·목소리·타이머·진행 저장으로 하고, 그 결과를
 * 사건으로 돌려준다. 화면 밖에 있어서 상태가 바뀌어도 화면은 보이는 것이 달라질 때만 그린다.
 *
 * 실기기 오디오(녹음·음성 합성·음성인식의 동시 사용)는 자동화 테스트로 검증하지 않는다.
 */
export type PlayRunner = NonNullable<ReturnType<typeof openPlayRunner>>;

/** 받아쓴 글과 듣기의 속사정은 화면이 통째로 다시 그릴 일이 아니다 — 글은 「방금 말한 것」 칸만 따로 읽는다. */
const HIDDEN_FROM_SCREEN: ReadonlySet<keyof PlayState> = new Set(['said', 'ear', 'mono']);

/** 회차를 연다. 읽을 구간이 대본에 없으면 null. */
export function openPlayRunner(script: SavedScript, session: SessionDetail) {
  const startIndex = script.lineIds.indexOf(session.start_line_id);
  const endIndex = script.lineIds.indexOf(session.end_line_id);
  if (startIndex < 0 || endIndex < 0) return null;
  const listenAll = session.my_character_ids.length === 0;
  const oneRole = isMonologue(script.characters);
  // 전체 듣기는 내 차례가 없다 — 독백 대본도 앱이 대사처럼 읽는다.
  const rules = { advance: session.advance, record: !!session.record, monologue: oneRole && !listenAll, listenAll };

  function firstRun() {
    const run = createRun({
      lines: script.lines,
      lineIds: script.lineIds,
      // 진행은 함께 말하는 줄까지 내 차례로 센다.
      myRoles: turnRoles(script.characters, session.my_character_ids),
      startIndex,
      endIndex,
      // 같은 배역 연속 대사는 한 차례로 묶는다(SOMA-806). 독백은 문장마다 따로 맞춘다.
      monologue: rules.monologue,
      // 말풍선 줄 수는 서버가 정한다(SOMA-938) — 바꿀 때 앱을 다시 내지 않는다.
      chunkLines: session.chunk_lines ?? undefined,
    });
    // 이어하기 — 서버가 아는 위치·시간부터(줄별 결과는 서버가 들고 있다).
    const at = session.current_line_id && session.progress_seq > 0 ? resumeRun(run, session.current_line_id) : run;
    return { ...at, elapsedMs: (session.elapsed_seconds ?? 0) * 1000 };
  }

  let state = createPlay(firstRun(), rules, Date.now());
  let shown = state;
  const listeners = new Set<() => void>();
  const inbox: PlayEvent[] = [];
  let draining = false;

  let mic: MicHandle;
  let stt: SttHandle;
  let queue: ProgressQueue | null = null;
  let voice: PartnerVoice = { engine: 'supertonic', deviceVoice: false, example: null };
  let voices = voicesOf(script);
  let speech: tts.SpeechQueueHandle | null = null;
  let tipHidden = true;
  let directionVoice = false;
  let cloudFallbackNoticed = false;
  /** 화면이 내려갔다. */
  let gone = false;
  /** 나가는 중이다 — 진행 저장 큐를 버리지 않고 마저 보내고, 화면은 더 그리지 않는다. */
  let left = false;
  let discarded = false;

  const timers = new Map<TurnTimer, ReturnType<typeof setTimeout>>();
  let noticeTimer: ReturnType<typeof setTimeout> | undefined;
  let speakingDirections = false;

  /** 줄별 시도 번호 — 같은 줄을 다시 말하면 1씩 늘어 이전 녹음을 대체한다(reading.recording). */
  const attempts = recordingAttempts(session);
  let sttActive = false;
  let openedAt = 0;
  /** 이번 차례에 인식기가 스스로 끝난 때. 그 뒤의 소리는 녹음기가 받는다. */
  let sttEndedAt: number | null = null;
  let micFailedAt: number | null = null;

  // ── 사건 받기 ───────────────────────────────────────────────────────────────

  /** 사건을 차례로 처리한다. 할 일을 하다 생긴 사건은 줄을 세운다. */
  function send(event: PlayEvent): void {
    inbox.push(event);
    if (draining) return;
    draining = true;
    const before = state;
    try {
      for (let e = inbox.shift(); e; e = inbox.shift()) {
        const [next, effects] = nextPlay(state, e, Date.now());
        state = next;
        effects.forEach(perform);
      }
    } finally {
      draining = false;
    }
    if (isReading(state) && !isReading(before)) startReadingAudio();
    // 모으던 진행을 멈출 때 바로 보낸다.
    if (state.run.status === 'paused' && before.run.status !== 'paused') queue?.flush();
    // 지금 줄부터 몇 줄만 미리 만든다 — 줄이 바뀔 때마다 창이 따라간다(SOMA-1000).
    const wanted = (s: PlayState) => [s.started, s.run.index, s.run.lines, s.run.aiMine];
    if (state.started && state.run.status !== 'done' && wanted(state).some((v, i) => v !== wanted(before)[i])) {
      if (voice.engine === 'cloud' || (voice.engine === 'supertonic' && tts.isReady())) primeSpeech();
    }
    // 나가는 화면은 멈춤 모양으로 다시 그리지 않는다 — 「나가기」를 누른 그 순간 멈춤 버튼·안내 줄을 새로 끼우면서 화면을 닫으면
    // 안드로이드(Fabric)가 떨어져 나간 화면에 뷰를 넣다가 addViewAt 예외로 앱을 껐다(11/2 폰 QA).
    if (left || state === before) return;
    const seen = shown;
    if ((Object.keys(state) as (keyof PlayState)[]).some((key) => !HIDDEN_FROM_SCREEN.has(key) && state[key] !== seen[key])) shown = state;
    listeners.forEach((fn) => fn());
  }

  function perform(effect: Effect): void {
    const { turn } = state;
    switch (effect.do) {
      case 'open':
        if (effect.stage === 'beat') readDirections(turn);
        else if (effect.stage === 'partner') void readPartner(turn);
        else void listen(turn);
        return;
      case 'close':
        for (const timer of timers.values()) clearTimeout(timer);
        timers.clear();
        if (effect.stage === 'partner') tts.stop();
        if (effect.stage === 'partner' || speakingDirections) stopDeviceVoice();
        speakingDirections = false;
        if (effect.stage === 'mine') dropTurn();
        return;
      case 'timer':
        return setTurnTimer(effect.name, effect.ms, turn);
      case 'notice_timer':
        clearTimeout(noticeTimer);
        noticeTimer = setTimeout(() => send({ type: 'notice', notice: null }), effect.ms);
        return;
      case 'collect':
        return void collect(turn, effect.keep);
      case 'collect_piece':
        return void collectPiece();
      case 'take_over':
        sttEndedAt = Date.now();
        void mic.start(vadOf(turn));
        return;
      case 'save':
        queue?.push(effect.body);
        return;
      case 'finish':
        // 마지막 줄까지 가 봤으면(인식된 대사가 없어도) 첫 사용자 화면은 졸업이다(SOMA-827). 중간에 멈춘 건 아니다.
        if (!state.ended?.early) {
          void markFirstUseDone('read');
          void markReadingFinished();
        }
        return;
      case 'log':
        return logAdvance(effect.name, effect.data);
    }
  }

  function setTurnTimer(name: TurnTimer, ms: number | null, turn: number): void {
    clearTimeout(timers.get(name));
    timers.delete(name);
    if (ms !== null) timers.set(name, setTimeout(() => send({ type: 'timer', name, turn }), ms));
  }

  // ── 상대 목소리와 지문 ─────────────────────────────────────────────────────────

  function presetFor(role: string): string {
    return voices.get(role) ?? 'F1';
  }

  function primeSpeech(): tts.SpeechQueueHandle {
    const cloud = voice.engine === 'cloud';
    const from = { scriptId: script.id, sessionId: session.id, model: voice.cloudModel };
    speech ??= tts.createQueueFor(script.id, cloud ? (line) => synthesizeCloudSpeech(line, from) : undefined);
    const { run } = state;
    const ahead: number[] = [];
    for (let i = run.index; i <= run.endIndex; i++) {
      const line = run.lines[i];
      // 「내 대사 AI로」를 켠 동안은 내 줄도 앱이 읽으니 함께 미리 만든다(SOMA-1249).
      if (line.type === 'dialogue' && (!run.myRoles.includes(line.role) || run.aiMine)) ahead.push(i);
    }
    speech.prime(aheadWindow(ahead, cloud).flatMap((i) => speechLinesOf(run, i, presetFor)));
    return speech;
  }

  async function readPartner(turn: number): Promise<void> {
    const spoken = await readPartnerTurn({
      run: state.run,
      scriptId: script.id,
      voice,
      presetFor,
      queue: primeSpeech,
      stale: () => gone || turn !== state.turn || state.stage !== 'partner',
      onVoice: (engine) => send({ type: 'voice', turn, engine }),
      onCloudFallback: () => {
        // 회차에서 처음일 때만 알린다.
        if (!cloudFallbackNoticed) send({ type: 'notice', notice: { kind: 'cloud_fallback' } });
        cloudFallbackNoticed = true;
      },
      micFailedAt: () => micFailedAt,
    });
    if (spoken) send({ type: 'spoken', turn });
  }

  /**
   * 지문을 기기 목소리로(서버·앱 목소리 아님, 비용 없음) 읽고, 다 읽으면 넘긴다. 읽기가 바로 끝나도(실패) 최소 시간은 보이고, 끝을
   * 알리지 않으면 넉넉한 시간 뒤에 놓아 준다.
   */
  function readDirections(turn: number): void {
    const texts = beatLines(state).map((i) => state.run.lines[i].text);
    const text = beatSpeechText(texts);
    const startedAt = Date.now();
    setTurnTimer('rest', beatSpeechTimeoutMs(texts, readingPlaybackRate()), turn);
    speakingDirections = true;
    // 목소리의 말은 상대 대사처럼 글자로 정한다 — 앱 표시 언어가 영어여도 한국어 지문은 한국어 목소리로 읽는다(SOMA-751).
    void speakWithDevice(text, '', { locale: speechLocaleFor(guessLanguage(text)) }).then(() => {
      if (turn !== state.turn || state.stage !== 'beat') return;
      speakingDirections = false;
      const rest = BEAT_MIN_MS - (Date.now() - startedAt);
      if (rest > 0) setTurnTimer('rest', rest, turn);
      else send({ type: 'timer', name: 'rest', turn });
    });
  }

  // ── 내 차례: 듣기와 녹음 ───────────────────────────────────────────────────────

  function vadOf(turn: number): (event: VadEvent) => void {
    return (event) => send({ type: 'vad', turn, event, sttFailed: stt.failed() });
  }

  async function listen(turn: number): Promise<void> {
    openedAt = Date.now();
    sttEndedAt = null;
    // 녹음이 켜진 회차인데 이 기기의 인식기가 소리를 남기지 못하면 녹음기로 받는다 — 받아쓰기보다 녹음이 먼저다.
    if (state.stt && (!rules.record || stt.canPersist())) {
      sttActive = stt.start(
        {
          onEvent: vadOf(turn),
          onInterim: (text) => send({ type: 'said', turn, text }),
          onEnd: () => send({ type: 'stt_end', turn }),
        },
        // 받아쓰기는 내 줄의 말로 듣는다(SOMA-751).
        { persist: rules.record, locale: speechLocaleFor(lineLanguage(state.run.lines[state.run.index] as DialogueLine)) },
      );
      if (sttActive) return send({ type: 'opened', turn, ok: true, stt: true });
    }
    const ok = await mic.start(vadOf(turn));
    if (!ok && turn === state.turn && state.stage !== 'none') micFailedAt = Date.now();
    send({ type: 'opened', turn, ok, stt: false });
  }

  /** 내 차례를 거둔다. 받아쓰기 마무리·마이크 정지가 늦거나 실패해도 정한 시간 안에 끝난다(11/2 QA). 올리기는 뒤에서 한다. */
  async function collect(turn: number, keep: boolean): Promise<void> {
    const lineId = state.run.lineIds[state.run.index];
    const text = sttActive ? ((await settleWithin<string | null>(stt.finish(), STT_FINISH_MAX_MS, null)) ?? state.said) : '';
    if (turn !== state.turn || state.stage !== 'mine') return;
    await settleWithin(takeRecording(lineId, text, keep), MIC_STOP_MAX_MS, undefined);
    if (turn !== state.turn || state.stage !== 'mine') return;
    sttActive = false;
    send({ type: 'collected', turn, text });
  }

  /** 독백 조각을 거둔다. 멈추거나 화면을 떠난 뒤에도 끝까지 한다. */
  async function collectPiece(): Promise<void> {
    const text = (sttActive ? await settleWithin(stt.finish(), STT_FINISH_MAX_MS, '') : '') || state.mono.piece;
    const lineId = pieceLine(state.run, state.mono.at, (id) => !!attempts[id]);
    await settleWithin(takeRecording(lineId, text, rules.record), MIC_STOP_MAX_MS, undefined);
    sttActive = false;
    send({ type: 'piece', text });
  }

  /**
   * 마이크를 닫고 녹음을 큐에 넣는다(reading.recording). STT 가 켜져 있으면 인식기가 남긴 파일(wav)을, 아니면 녹음기 파일(m4a)을 쓴다.
   * 인식기가 먼저 끝나 녹음기가 이어받은 차례는 둘 다 있다 — 받아쓴 글이 있으면 말은 인식기 파일에 들어 있고, 글 없이 끝났으면 그 뒤에
   * 말했을 녹음기 파일을 쓴다. 안 쓴 파일은 지운다.
   *
   * 인식기 녹음은 여기서 동기로 떼어 내고(다음 줄과 섞이지 않게) 녹음기는 닫는 데까지만 기다린다. 파일이 다 써지기를 기다리고 큐에 넣는
   * 일은 뒤에서 한다(SOMA-631: audioend 대기 때문에 자동 넘김이 느려졌다).
   */
  async function takeRecording(lineId: string, text: string, keep: boolean): Promise<void> {
    const sttUsed = sttActive;
    const detached = sttUsed ? stt.detachRecording() : Promise.resolve(null);
    // 번호는 닫는 순간 잡고, 보내지 않으면 돌려놓는다 — 독백은 번호가 없는 문장을 「아직 녹음이 없는 문장」으로 본다(pieceLine).
    const attemptNo = nextAttemptNo(attempts, lineId);
    if (keep) attempts[lineId] = attemptNo;
    const startedAt = openedAt;
    const heardUntil = sttEndedAt;
    const fromMic = await mic.stop();
    const endedAt = Date.now();
    void (async () => {
      const sttUri = await detached;
      const micUri = fromMic?.uri ?? null;
      const useStt = !!sttUri && (!micUri || !!text.trim());
      const uri = useStt ? sttUri : micUri;
      for (const file of [sttUri, micUri]) if (file && (file !== uri || !keep)) await deleteDeviceFile(file).catch(() => undefined);
      if (!uri || !keep) return false;
      const kind = useStt ? 'stt_persist' : 'recorder';
      const fields = transcriptFields({ sttUsed, text });
      const outcome = await enqueueLineRecording({
        requestId: newRequestId(),
        sessionId: session.id,
        lineId,
        attemptNo,
        uri,
        contentType: contentTypeFor(uri, kind),
        durationMs: Math.max(0, useStt ? (heardUntil ?? endedAt) - startedAt : fromMic?.durationMs || endedAt - startedAt),
        transcript: fields.transcript,
        transcriptSource: fields.transcript_source,
      });
      if (outcome.kind === 'queued') return true;
      if (outcome.reason === 'empty' || outcome.reason === 'missing') logEvent('reading_recording_empty', { kind, reason: outcome.reason, platform: Platform.OS });
      // 너무 길거나 커서 보내지 못한 녹음은 위쪽에 잠깐 알리고 진행은 막지 않는다.
      else send({ type: 'notice', notice: { kind: 'dropped', count: 1 } });
      return false;
    })()
      .catch(() => false)
      .then((queued) => {
        if (keep && !queued && attempts[lineId] === attemptNo) attempts[lineId] = attemptNo - 1;
      });
  }

  /** 끝나지 않은 차례를 닫는다(일시정지·나가기·줄 옮기기). 그 소리는 녹음에 들어가지 않으므로 조각 파일은 지운다. */
  function dropTurn(): void {
    const files: Promise<string | null | undefined>[] = [mic.stop().then((r) => r?.uri)];
    stt.abort();
    if (sttActive) files.push(stt.detachRecording());
    sttActive = false;
    for (const file of files) void file.then((uri) => (uri ? deleteDeviceFile(uri) : undefined)).catch(() => undefined);
  }

  // ── 화면이 부르는 것 ───────────────────────────────────────────────────────────

  /** [시작]을 눌렀다(또는 시작 안내가 없었다). 누르기 전에는 읽은 것이 없다. */
  const begun = () => state.started && state.hold !== 'tip';

  function start(ready: PartnerVoice): void {
    voice = ready;
    const hold = !tipHidden && rules.advance === 'silence' ? 'tip' : null;
    // 독백에서는 지문을 읽지 않는다 — 앱이 듣는 중이다.
    send({ type: 'start', hold, engine: ready.engine, readsDirections: directionVoice && ready.deviceVoice && !oneRole });
    // 준비하는 동안 화면을 떠나 있었으면 멈춘 채 시작한다 — 배경으로 가는 사건은 이미 지나갔다.
    if (!hold && AppState.currentState === 'background') send({ type: 'pause', cut: false });
  }

  /** 읽은 데까지 저장하고 나간다. 저장은 기다리지 않는다 — 화면을 떠난 뒤에도 마저 보낸다. 이미 나가는 중이면 false. */
  function leave(): boolean {
    if (left) return false;
    left = true;
    if (state.run.status === 'done' || !begun()) return true;
    send({ type: 'leave' });
    if (queue) trackLeavingSave(queue.flushed());
    return true;
  }

  function mount(): () => void {
    gone = false;
    left = false;
    const opened = openProgressQueue(session.id, {
      send: reportCompletion((body) => saveProgress(session.id, body), {
        fetchDetail: () => fetchSession(session.id),
        onView: (view) => {
          if (gone) return;
          send({ type: 'different', view });
          const { startIndex: from, endIndex: to, myRoles } = state.run;
          if (view.kind === 'ready') setLastRunReview({ sessionId: session.id, startIndex: from, endIndex: to, myRoles, different: view.lines });
        },
      }),
      completion: completionSaveOf(session.id),
      // 고품질 목소리로 읽는 동안은 모으지 않는다 — 서버가 지금 줄을 보고 어느 줄부터 만들지 정한다(reading.cloud-voice).
      holdMs: () => (voice.engine === 'cloud' ? 0 : PROGRESS_HOLD_MS),
      initialSeq: session.progress_seq ?? 0,
      onClosed: () => send({ type: 'closed' }),
    });
    queue = opened;
    const cut = () => send({ type: 'pause', cut: true });
    // 배경으로 가면(화면 끔·다른 앱) 어느 회차든 멈춘다 — 리딩 백그라운드 재생은 1.1.1 출시 전에 iOS·안드로이드 모두 뺐다(11/3 사용자
    // 결정). iOS 의 inactive 는 멈추지 않는다 — 권한 창이 만든 inactive 가 권한 응답 뒤 시작한 다음에야 와서 첫 리딩이 멈춘 채
    // 시작했다(SOMA-1052). 화면 끔·다른 앱은 background 까지 가고, 전화·이어폰 뽑힘은 소리가 끊겨 아래에서 멈춘다.
    const background = AppState.addEventListener('change', (next) => {
      if (next === 'background' && state.started) send({ type: 'pause', cut: false });
    });
    // 전화·이어폰 뽑힘으로 소리가 실제로 끊긴 때. onAudioInterrupted 는 iOS 의 오디오 세션이, onPlaybackCut 은 상대 대사를 틀던
    // 재생기가 알린다. 끊긴 재생은 끝난 것으로 돌아와서, 여기서 멈추지 않으면 그 줄을 읽은 것으로 치고 넘어갔다.
    const offs = [
      () => background.remove(),
      onAudioInterrupted(cut),
      tts.onPlaybackCut(cut),
      // 읽는 동안 기기 목소리 모델을 붙잡는다. 떠나면 잠시 뒤 메모리에서 놓아, 이어서 찍는 영상이 그 메모리를 쓴다.
      tts.hold(),
    ];
    return () => {
      // iOS 는 밀어서 나가기를 막지 않아 화면이 바로 내려간다(SOMA-966). 큐를 닫기 전에 읽은 데까지 넣는다.
      leave();
      gone = true;
      // 완료 저장이 아직 닿지 않았으면(끊김) 화면을 떠나도 몇 분 더 보내 결과가 회차 상세에 남는다. 앱을 끄면 다음에 켤 때
      // 보낸다(completion-saves). 나갈 때의 마지막 위치도 화면 밖에서 마저 보낸다.
      closeProgressQueue(session.id, opened);
      queue = null;
      offs.forEach((off) => off());
      clearTimeout(noticeTimer);
      speech?.cancel();
      speech = null;
      tts.stop();
      stopDeviceVoice();
      setReadingPlaybackRate(1);
    };
  }

  return {
    session,
    send,
    start,
    leave,
    mount,
    /** 화면을 떠났다. */
    gone: () => gone,
    state: () => state,
    /** 화면이 그릴 상태 — 받아쓴 글만 바뀌면 같은 것을 돌려준다. */
    shown: () => shown,
    subscribe(fn: () => void): () => void {
      listeners.add(fn);
      return () => void listeners.delete(fn);
    },
    /** 마이크와 받아쓰기는 훅이 들고 있다. */
    attach(devices: { mic: MicHandle; stt: SttHandle }): void {
      ({ mic, stt } = devices);
    },
    /** 배역 고르기에서 고른 값과 이 기기의 사정. */
    configure(input: { prefs: ListenPrefs; stt: boolean; tipHidden: boolean }): void {
      ({ tipHidden } = input);
      directionVoice = input.prefs.directionVoice;
      // 읽는 속도(SOMA-952)는 이 회차의 모든 목소리에 든다.
      setReadingPlaybackRate(input.prefs.rate);
      send({ type: 'settings', stt: input.stt, pauseMs: pauseMsFor(input.prefs.pauseSec) });
    },
    /** 상대 목소리를 준비하고 시작한다. 시작하지 못했으면 화면이 보일 까닭을, 그사이 화면을 떠났으면 null 을 돌려준다. */
    async prepare(prompts: VoicePrompts): Promise<Exclude<VoiceSetup, { kind: 'ready' }> | null> {
      const setup = await preparePartnerVoice({
        ...prompts,
        run: state.run,
        scriptId: script.id,
        sessionId: session.id,
        presetFor,
        readsDirections: directionVoice,
        gone: () => gone,
        warmUp: async (ready) => {
          voice = ready;
          await primeSpeech().first();
        },
      });
      if (setup?.kind !== 'ready') return setup;
      start(setup.voice);
      return null;
    },
    /** 리딩 중 줄 고치기(SOMA-728) — 고친 대본을 진행에 반영한다. */
    edit(fresh: SavedScript): void {
      voices = voicesOf(fresh);
      send({ type: 'edit', script: { lines: fresh.lines, lineIds: fresh.lineIds, myRoles: turnRoles(fresh.characters, session.my_character_ids) } });
    },
    /** 「내 대사 AI로」(SOMA-1249) — 켠 동안 내 줄도 상대 줄처럼 읽고 마이크를 열지 않는다. */
    toggleAiMine(): void {
      const { status, aiMine } = state.run;
      send({ type: 'toggle_ai_mine' });
      if (state.run.aiMine !== aiMine) logEvent('reading_ai_mine_toggled', { on: !aiMine, at: status, reading_session_id: session.id });
    },
    /** [시작] 전에 나가면 회차를 지운다 — 상세 목록·이어 읽기에 「진행 중 · 0/N」이 쌓이지 않게. 지우기는 기다리지 않는다. */
    discardIfUnstarted(): void {
      const unstarted = discardOnExit({ started: begun(), progressSeq: session.progress_seq, recordingCount: session.recordings?.length ?? 0, closed: state.closed });
      if (discarded || !unstarted) return;
      discarded = true;
      trackLeavingSave(deleteSession(session.id));
    },
  };
}

/** 서버가 정한 「내 배역이 아닐 때 읽을 목소리」. */
function voicesOf(script: SavedScript): Map<string, string> {
  return new Map(script.characters.map((c) => [c.name, c.voice] as const));
}

function isReading(s: PlayState): boolean {
  return s.started && s.hold !== 'tip' && s.run.status !== 'done';
}
