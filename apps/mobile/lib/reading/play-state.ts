/**
 * 리딩 실행(R9, reading.session)의 전이 — 순수 함수. 화면·소리·마이크·서버를 모른다.
 *
 * 사건 하나를 받아 다음 상태와 화면 밖에서 할 일(Effect)을 돌려준다. 할 일은 play-runner 가 한다. 지금 무엇을 하는 차례인지(Stage)는
 * 상태에서 셈한다 — 줄이 바뀌거나 멈추거나 지문을 띄우면 앞 차례를 닫고 새로 연다. 줄 자체의 규칙은 session-run 이 갖고 있다.
 *
 * 차례는 열 때마다 번호(turn)가 오르고, 차례 안에서 온 사건은 그 번호를 들고 온다. 마이크를 열고 받아쓰기를 거두는 데는 시간이
 * 걸려서 그사이 멈추거나 같은 줄을 새로 열 수 있다. 번호가 다르면 지난 차례의 것이라 버린다. 그러지 않으면 한 줄의 녹음이 두 번
 * 올라가거나 새로 연 차례가 넘어간다.
 */
import { getAppConfig } from '../app-config.ts';
import { readingStopCounted } from '../practice/counted.ts';
import { beatMs, beatSpeechText, directionsBefore } from './direction-beat.ts';
import { isWordless, saidEnough, spokenCoverage, stableAdvanceDelay } from './line-coverage.ts';
import { speechParts, type SpeechPart } from './line-language.ts';
import { liveSentence, turnSentences } from './long-line.ts';
import { finishMonologueRun, livePosition, monologueChunks, monologueResults, sentenceIndexes, withMonologueSaid } from './monologue.ts';
import { tooSoonAfterLineChange } from './next-tap-guard.ts';
import type { ProgressPayload } from './progress-queue.ts';
import { RECORDING_MAX_MS } from './recording-plan.ts';
import { readDialogueCount, readMyDialogueCount, type DifferentView } from './session-results.ts';
import {
  advance,
  applyLineEdit,
  back,
  jumpTo,
  pause,
  progressPayload,
  recordSaid,
  resume,
  setAiMine,
  stoppedProgressPayload,
  stopRun,
  turnSpan,
  type LineAid,
  type RunConfig,
  type RunState,
} from './session-run.ts';
import { speakableText } from './tts/speakable.ts';
import type { DialogueLine, ReadingAdvance } from './types.ts';
import { currentVad, type VadEvent } from './vad.ts';
import type { PartnerVoiceEngine } from './voice-capability.ts';

/** 내 차례 닫기가 이보다 오래 걸릴 때만 [다음]을 「넘기는 중」으로 바꾼다(빠른 닫기에서 깜빡임 막기). */
export const CLOSING_LABEL_DELAY_MS = 250;
/** 독백에서 받아쓴 글로 읽는 위치를 다시 재는 간격 — 중간 결과마다 전체를 맞추지 않게. */
const MONO_POSITION_MS = 700;
const NOTICE_MS = 4000;
/** 지나간 대사로 돌아갈 때 안내에 보이는 대사 앞부분의 글자 수. */
const JUMP_PREVIEW = 15;

/** 자동 넘김을 멈춘 까닭 — tip 은 [시작] 전(첫 줄을 읽지 않는다), mask_sheet 는 대사 보기 고르기(듣기·상대 읽기는 이어진다). */
export type Hold = 'tip' | 'mask_sheet' | null;

/** 지금 하는 일. beat 는 대사 앞 지문을 띄워 두는 멈춤(SOMA-937)이라 상대 읽기도 마이크도 열지 않는다. */
export type Stage = 'none' | 'beat' | 'partner' | 'mine' | 'monologue';

/** 내 차례의 시간 넘김 안내 — 오래 말이 없음 · 녹음 3분. */
export type TurnNote = null | 'silence' | 'limit';

/** 위쪽에 잠깐 보이는 알림. */
export type Notice = null | { kind: 'dropped'; count: number } | { kind: 'cloud_fallback' } | { kind: 'jump'; text: string };

/** 회차 동안 바뀌지 않는 것. */
export type PlayRules = {
  /** silence 는 말이 끝나면, manual 은 [다음]으로, timed(핸즈프리, SOMA-954)는 마이크 없이 정한 시간 뒤에 넘어간다. */
  advance: ReadingAdvance;
  record: boolean;
  /** 배역이 하나뿐인 대본(SOMA-597) — 처음부터 끝까지 끊지 않고 듣고, 끝낸 뒤 문장별로 맞춘다. */
  monologue: boolean;
  /** 전체 듣기(1.1.1) — 내 배역이 없어 모든 대사를 앱이 읽는다. */
  listenAll: boolean;
};

/** 지금 차례 하나의 듣기 상태. 차례가 바뀌면 새로 시작한다. */
type Ear = {
  /** 받아쓰기로 듣고 있다. 아니면 음량만 재는 녹음기다. */
  stt: boolean;
  /** 인식기가 스스로 끝났다 — 글이 더 늘지 않으니 글자 수를 기다리지 않는다. */
  sttStopped: boolean;
  /**
   * 말 끝에 받아쓴 글이 모자라 넘기지 않았다. 인식기의 마지막 결과는 말 끝보다 늦게 오기도 해서(SOMA-646), 그 뒤에 글이 기준을
   * 넘으면 다시 소리가 나지 않아도 넘긴다. 이 표시가 없으면 조용한 채로 줄이 멈췄다(SOMA-804).
   */
  shortAtEnd: boolean;
  /** 전사·녹음을 거두는 중 — next 는 거둔 뒤 넘기고, stay 는 녹음 3분이라 줄에 그대로 둔다. 겹쳐도 한 번만 거둔다. */
  closing: null | 'next' | 'stay';
  /** 이 차례의 녹음은 이미 올렸거나 없다 — 줄이 끝날 때 다시 올리지 않는다. */
  collected: boolean;
  /** 자동 넘김을 멈춘 동안 일어난 넘김 — 풀면 한다. */
  deferred: null | 'advance' | 'end_turn';
};

/** 독백의 듣기 — 인식기가 스스로 끝나거나(오래 쉼) 녹음이 3분에 이르면 그 조각만 거두고 곧바로 새 조각을 연다. 글은 조각을 넘어 잇는다. */
type Mono = {
  /** 이번 실행에서 처음 듣기 시작한 줄 — 맞춰 볼 문장은 여기부터다. */
  from: number | null;
  /** 지금 조각을 연 줄. */
  at: number;
  done: string;
  piece: string;
  /** 조각을 거두는 중. 다음 조각은 이것이 끝난 뒤에 연다 — 인식기가 끝나기 전에 다시 켜면 앞 듣기의 끝이 새 듣기를 끝낸다. */
  closing: boolean;
  /** [끝내기]를 눌렀다 — 거두면 새 조각을 열지 않고 결과를 낸다. */
  finishing: boolean;
  /** 읽는 위치를 마지막으로 잰 때. */
  followedAt: number;
};

export type PlayState = {
  rules: PlayRules;
  /** 진행. elapsedMs 는 clock 까지 쌓인 시간이다(elapsedAt). */
  run: RunState;
  /** 흐르는 시간의 시작. 멈춰 있으면 null. */
  clock: number | null;
  /** 목소리 준비를 마치고 대본을 띄웠다. */
  started: boolean;
  hold: Hold;
  /** 서버가 회차를 닫았다(409 session_closed). */
  closed: boolean;
  /** 받아쓰기를 쓰는 회차인가. */
  stt: boolean;
  /** 자동 넘김(timed)이 쉬는 시간. */
  pauseMs: number;
  engine: PartnerVoiceEngine;
  /** 지금 상대 줄을 실제로 내는 방식(서버 음성을 못 받은 줄은 engine 과 다르다). */
  lineEngine: PartnerVoiceEngine | null;
  /** 지문 읽어 주기(SOMA-1117)를 켰고 기기 목소리가 있다. */
  readsDirections: boolean;
  /** 지문 멈춤을 마친 줄 — 같은 줄의 멈춤은 한 번만(멈춤·재개로 다시 뜨지 않는다). */
  beatDoneAt: number | null;
  /** 줄이 바뀌거나 지문 멈춤이 끝난 때 — 그 직후의 [다음]은 두 번 누름으로 본다(next-tap-guard). */
  shownAt: number;
  stage: Stage;
  turn: number;
  ear: Ear;
  mono: Mono;
  /** 마이크가 듣고 있다. */
  listening: boolean;
  /** 이번 차례에 인식기가 지금까지 알아들은 글. */
  said: string;
  /** 지금 내 차례를 끝냈다 — 가린 내 대사를 원문으로 펼친다(SOMA-785). 새 차례가 열리면 풀린다. */
  turnDone: boolean;
  /** 차례를 닫는 데 시간이 걸린다 — [다음]을 「넘기는 중」으로 보인다. */
  slow: boolean;
  note: TurnNote;
  /** 가린 대사의 도움(첫 단어·원문). 그 차례에만 든다. */
  aid: LineAid;
  /** 긴 대사(SOMA-1298)에서 지금 읽는 문장. */
  sentence: number;
  /** 전화·이어폰 뽑힘으로 소리가 끊겨 멈췄다 — 멈춘 화면에 그 까닭을 알린다(R9.18 변형). 멈출 때마다 새로 정한다. */
  interrupted: boolean;
  notice: Notice;
  monoResult: ReturnType<typeof monologueResults> | null;
  different: DifferentView;
  /** 어떻게 끝났나. counted 는 연습으로 센 회차, early 는 멈춘 채 「그만하기」로 끝낸 회차다. */
  ended: { counted: boolean; early: boolean } | null;
};

/** 차례 안에서 거는 타이머. 차례를 닫으면 모두 풀린다. */
export type TurnTimer = 'rest' | 'late' | 'stable' | 'limit' | 'again' | 'slow' | 'follow';

export type PlayEvent =
  | { type: 'settings'; stt: boolean; pauseMs: number }
  | { type: 'start'; hold: 'tip' | null; engine: PartnerVoiceEngine; readsDirections: boolean }
  // 배우가 누른 것
  | { type: 'open_sheet' }
  | { type: 'release' }
  | { type: 'next' }
  | { type: 'back' }
  | { type: 'jump'; index: number }
  | { type: 'read_from'; index: number }
  | { type: 'pause'; cut: boolean }
  | { type: 'resume' }
  | { type: 'stop' }
  | { type: 'toggle_ai_mine' }
  | { type: 'edit'; script: Pick<RunConfig, 'lines' | 'lineIds' | 'myRoles'> }
  | { type: 'aid'; aid: LineAid }
  | { type: 'sentence'; at: number }
  | { type: 'leave' }
  // 차례 안에서 온 것
  | { type: 'timer'; turn: number; name: TurnTimer }
  | { type: 'voice'; turn: number; engine: PartnerVoiceEngine }
  | { type: 'spoken'; turn: number }
  | { type: 'opened'; turn: number; ok: boolean; stt: boolean }
  | { type: 'vad'; turn: number; event: VadEvent; sttFailed: boolean }
  | { type: 'said'; turn: number; text: string }
  | { type: 'stt_end'; turn: number }
  | { type: 'collected'; turn: number; text: string }
  // 차례가 지나도 받는 것
  | { type: 'piece'; text: string }
  | { type: 'notice'; notice: Notice }
  | { type: 'different'; view: DifferentView }
  | { type: 'closed' };

export type Effect =
  | { do: 'open'; stage: Exclude<Stage, 'none'> }
  | { do: 'close'; stage: Stage }
  | { do: 'timer'; name: TurnTimer; ms: number | null }
  | { do: 'notice_timer'; ms: number }
  /** 받아쓰기를 마무리하고 녹음을 거둔다. keep 이 거짓이면 올리지 않고 지운다. 끝나면 collected. */
  | { do: 'collect'; keep: boolean }
  /** 독백 조각을 거둬 올린다. 끝나면 piece. */
  | { do: 'collect_piece' }
  /** 인식기가 스스로 끝났다 — 침묵은 녹음기로 잰다. */
  | { do: 'take_over' }
  | { do: 'save'; body: ProgressPayload }
  | { do: 'finish' }
  | { do: 'log'; name: string; data: Record<string, string | number | boolean> };

const newEar = (): Ear => ({ stt: false, sttStopped: false, shortAtEnd: false, closing: null, collected: false, deferred: null });

export function createPlay(run: RunState, rules: PlayRules, now: number): PlayState {
  return {
    rules,
    run,
    clock: null,
    started: false,
    hold: null,
    closed: false,
    stt: false,
    pauseMs: 0,
    engine: 'supertonic',
    lineEngine: null,
    readsDirections: false,
    beatDoneAt: null,
    shownAt: now,
    stage: 'none',
    turn: 0,
    ear: newEar(),
    mono: { from: null, at: run.index, done: '', piece: '', closing: false, finishing: false, followedAt: 0 },
    listening: false,
    said: '',
    turnDone: false,
    slow: false,
    note: null,
    aid: 'none',
    sentence: 0,
    interrupted: false,
    notice: null,
    monoResult: null,
    different: { kind: 'waiting' },
    ended: null,
  };
}

// ── 상태에서 셈하는 것 ────────────────────────────────────────────────────────

/** 일시정지를 뺀 흐른 시간. */
export function elapsedAt(s: Pick<PlayState, 'run' | 'clock'>, now: number): number {
  return s.run.elapsedMs + (s.clock === null ? 0 : now - s.clock);
}

/** 지금 줄 자리에 띄울 지문(줄 번호). 없으면 빈 목록. 멈춘 동안에도 그대로 보인다. */
export function beatLines(s: PlayState): number[] {
  if (s.rules.monologue || !s.started || s.hold === 'tip' || s.run.status === 'done' || s.beatDoneAt === s.run.index) return [];
  const lines = directionsBefore(s.run.lines, s.run.index);
  return lines.length > 0 && beatMs(textsOf(s.run, lines)) > 0 ? lines : [];
}

/** 독백에서 지금 말풍선 다음 말풍선. 마지막이면 null — 그때 [다음]은 「끝내기」다(SOMA-934). */
export function nextMonoChunk(run: RunState): { start: number; end: number } | null {
  const chunks = monologueChunks(run.lines, run.startIndex, run.endIndex, run.chunkLines);
  const at = chunks.findIndex((c) => Math.max(run.index, run.startIndex) <= c.end);
  return at < 0 ? null : (chunks[at + 1] ?? null);
}

/**
 * 상대 줄을 소리 낼 조각들. 로마자 아랍어 줄은 서버가 바꿔 둔 아랍 문자를 아랍어로, 한 줄에 다른 말이 이어지면(「고맙습니다. شكراً」)
 * 조각마다 그 말로 읽는다(SOMA-751). 「?」「?!」처럼 기호만 있는 조각은 이상한 소리로 읽혀서 뺀다(SOMA-951). part 는 빼기 전의
 * 번호다 — 서버도 뺀 조각까지 센다.
 */
export function voicedParts(line: DialogueLine): (SpeechPart & { part: number })[] {
  return speechParts(line)
    .map((piece, part) => ({ ...piece, text: speakableText(piece.text), part }))
    .filter((piece) => !isWordless(piece.text));
}

function stageOf(s: PlayState): Stage {
  const { status } = s.run;
  if (!s.started || s.closed || s.hold === 'tip' || (status !== 'mine' && status !== 'partner')) return 'none';
  if (s.rules.monologue && status === 'mine') return 'monologue';
  return beatLines(s).length > 0 ? 'beat' : status;
}

function textsOf(run: RunState, indexes: number[]): string[] {
  return indexes.map((i) => run.lines[i].text);
}

function turnLines(run: RunState): DialogueLine[] {
  const { start, end } = turnSpan(run);
  return run.lines.slice(start, end + 1) as DialogueLine[];
}

/** 이번 내 차례에 말할 글 — 묶인 대사(SOMA-806)는 묶음 전체다. */
function turnText(run: RunState): string {
  return turnLines(run).map((l) => l.text).join(' ');
}

function monoHeard(s: PlayState): string {
  return [s.mono.done, s.mono.piece].filter(Boolean).join(' ');
}

/** 멈추거나 나갈 때 저장할 실행 — 독백이면 지금 문장 앞까지 말한 것을 싣는다. */
function withHeard(s: PlayState, run: RunState): RunState {
  return s.rules.monologue && s.mono.from !== null && s.stt ? withMonologueSaid(run, s.mono.from, monoHeard(s)) : run;
}

// ── 전이 ────────────────────────────────────────────────────────────────────

/** 사건 하나를 받은 다음 상태와 할 일. 지난 차례의 사건이면 상태를 그대로 돌려준다. */
export function nextPlay(prev: PlayState, event: PlayEvent, now: number): [PlayState, Effect[]] {
  if ('turn' in event && (event.turn !== prev.turn || prev.stage === 'none')) return [prev, []];
  // 이 전이만 쓰는 사본이라 아래에서 고친다.
  const s: PlayState = { ...prev, ear: { ...prev.ear }, mono: { ...prev.mono } };
  const effects: Effect[] = [];
  handle(event);
  settle();
  return [s, effects];

  function handle(e: PlayEvent): void {
    switch (e.type) {
      case 'settings':
        s.stt = e.stt;
        s.pauseMs = e.pauseMs;
        return;
      case 'start':
        s.started = true;
        s.hold = e.hold;
        s.engine = e.engine;
        s.readsDirections = e.readsDirections;
        return;
      case 'open_sheet':
        s.hold ??= 'mask_sheet';
        return;
      case 'release': {
        s.hold = null;
        const { deferred } = s.ear;
        s.ear.deferred = null;
        if (deferred === 'advance') goNext();
        // 내 말이 끝나 있었으면 침묵을 한 번 더 잰 뒤 넘긴다 — 시트를 닫고 다시 말하기 시작하면 그 말이 끝나기를 기다린다.
        else if (deferred === 'end_turn') timer('again', currentVad().silenceMs);
        return;
      }
      case 'next':
        return pressNext();
      case 'back':
        // 내 차례를 닫는 중(녹음 거두기)이면 그 넘김이 끝날 때까지 받지 않는다.
        if (!s.ear.closing) commit(back(s.run));
        return;
      case 'jump': {
        if (s.ear.closing) return;
        const to = jumpTo(s.run, e.index);
        if (to === s.run) return;
        commit(to);
        const text = [...to.lines[e.index].text.trim()];
        notify({ kind: 'jump', text: text.length > JUMP_PREVIEW ? `${text.slice(0, JUMP_PREVIEW).join('').trimEnd()}…` : text.join('') });
        return;
      }
      case 'read_from':
        return readFrom(e.index);
      case 'pause': {
        if (s.run.status !== 'mine' && s.run.status !== 'partner') return;
        setRun(withHeard(s, pause(s.run)));
        s.interrupted = e.cut;
        save();
        return;
      }
      case 'resume':
        return setRun(resume(s.run));
      case 'stop':
        return stop();
      case 'toggle_ai_mine':
        // 켜면 지금 내 차례도 그 줄부터 앱이 읽는다(닫는 중인 차례는 그대로 마무리). 끄면 지금 읽는 줄은 마저 읽고 다음 내 대사부터다.
        return commit(setAiMine(s.run, !s.run.aiMine, { keepTurn: !!s.ear.closing }));
      case 'edit': {
        const edited = applyLineEdit(s.run, e.script);
        if (edited.status === 'done') return commit(edited);
        setRun(edited);
        return save();
      }
      case 'aid':
        s.aid = e.aid;
        return;
      case 'sentence':
        s.sentence = e.at;
        return;
      case 'leave':
        // 떠난 뒤에는 결과를 내지 않는다 — 읽은 데까지의 위치와 말한 것만 저장한다.
        if (s.run.status === 'done') return;
        s.mono.finishing = false;
        setRun(withHeard(s, pause(s.run)));
        return save();
      case 'timer':
        return onTimer(e.name);
      case 'voice':
        s.lineEngine = e.engine;
        return;
      case 'spoken':
        return passOn('advance');
      case 'opened':
        return onOpened(e.ok, e.stt);
      case 'vad':
        return onVad(e.event, e.sttFailed);
      case 'said':
        return onSaid(e.text);
      case 'stt_end':
        return onSttEnd();
      case 'collected':
        return onCollected(e.text);
      case 'piece':
        return onPiece(e.text);
      case 'notice':
        return notify(e.notice);
      case 'different':
        s.different = e.view;
        return;
      case 'closed':
        // 끝낸 뒤의 409 는 응답을 잃은 완료 저장이라 완료 화면을 그대로 둔다.
        s.closed = s.run.status !== 'done';
        return;
    }
  }

  /** 사건을 받은 뒤 — 할 차례가 바뀌었으면 앞 차례를 닫고 새로 연다. 시계도 여기서 켜고 끈다. */
  function settle(): void {
    const moved = s.run.index !== prev.run.index;
    if (moved) {
      s.aid = 'none';
      s.sentence = 0;
    }
    if (moved || beatLines(s).length > 0 !== beatLines(prev).length > 0) s.shownAt = now;
    const stage = stageOf(s);
    // 독백은 읽는 위치(index)가 옮겨도 같은 차례다 — 끊지 않고 듣는다.
    if (stage !== prev.stage || (moved && stage !== 'monologue')) {
      if (prev.stage !== 'none') close(prev.stage);
      s.stage = stage;
      if (stage !== 'none') open();
    }
    const ticking = s.started && !s.closed && s.hold !== 'tip' && (s.run.status === 'mine' || s.run.status === 'partner');
    if (ticking) s.clock ??= now;
    else {
      setRun(s.run);
      s.clock = null;
    }
  }

  // ── 차례 열고 닫기 ──

  function close(stage: Stage): void {
    // 일시정지·나가기로 닫혀도 듣던 독백 조각은 거둬 올린다 — 이어서 할 때 앞을 다시 말하지 않는다.
    if (stage === 'monologue') closePiece();
    effects.push({ do: 'close', stage });
    s.ear = newEar();
    s.listening = false;
    s.slow = false;
    s.lineEngine = null;
  }

  function open(): void {
    s.turn += 1;
    s.turnDone = false;
    s.note = null;
    // 독백은 이어 듣는 것이라 그대로 두고, 읽는 문장이 옮길 때 푼다(settle).
    if (s.stage !== 'monologue') s.aid = 'none';
    // 긴 대사는 첫 문장부터다 — [이전]·지나간 대사 누르기·이어서는 같은 줄을 처음부터 다시 한다(SOMA-1298).
    s.sentence = 0;
    s.said = '';
    switch (s.stage) {
      case 'beat': {
        const texts = textsOf(s.run, beatLines(s));
        if (s.readsDirections && beatSpeechText(texts)) effects.push({ do: 'open', stage: 'beat' });
        else timer('rest', beatMs(texts));
        return;
      }
      case 'partner': {
        // 「...」처럼 소리 낼 글자가 없는 상대 줄은 목소리 없이 잠깐 쉬었다 넘긴다(SOMA-962). 글로 보기는 그대로 버튼을 기다리고,
        // 예시 대본은 줄마다 녹음된 소리가 있어 그대로 튼다.
        const lines = turnLines(s.run);
        const silent = s.engine !== 'text_only' && s.engine !== 'example' && lines.every((l) => voicedParts(l).length === 0);
        if (silent) timer('rest', beatMs(lines.map((l) => speakableText(l.text))));
        else effects.push({ do: 'open', stage: 'partner' });
        return;
      }
      case 'mine': {
        const text = turnText(s.run);
        if (s.rules.advance === 'silence' && isWordless(text)) {
          // 「...」처럼 소리 낼 글자가 없는 내 줄은 쉬는 줄이다(SOMA-962). 침묵을 재려면 먼저 소리가 나야 해서, 말없이 있으면 줄이
          // 넘어가지 않았다. 마이크를 켜지 않고 잠깐 보여 준 뒤 넘긴다. [다음]으로 넘기는 회차는 버튼을 기다린다.
          s.ear.collected = true;
          timer('rest', beatMs([text]));
        } else if (s.rules.advance === 'timed') timer('rest', s.pauseMs);
        else effects.push({ do: 'open', stage: 'mine' });
        return;
      }
      case 'monologue':
        s.said = monoHeard(s);
        // 앞 조각을 아직 거두는 중이면 끝난 뒤에 연다(onPiece).
        if (s.mono.closing) return;
        s.mono.from ??= s.run.index;
        s.mono.at = s.run.index;
        s.mono.piece = '';
        effects.push({ do: 'open', stage: 'monologue' });
    }
  }

  // ── 진행 ──

  /** 실행을 바꾼다. 지금까지 흐른 시간을 먼저 쌓는다. */
  function setRun(run: RunState): void {
    if (run === s.run && s.clock === null) return;
    const elapsedMs = elapsedAt(s, now);
    s.run = elapsedMs === run.elapsedMs ? run : { ...run, elapsedMs };
    if (s.clock !== null) s.clock = now;
  }

  function save(): void {
    effects.push({ do: 'save', body: progressPayload(s.run) });
  }

  function commit(run: RunState, end = { counted: true, early: false }): void {
    if (run === s.run) return;
    const moved = run.index !== s.run.index;
    setRun(run);
    if (run.status === 'done') {
      s.ended = end;
      if (end.counted) save();
      effects.push({ do: 'finish' });
    } else if (moved && run.leadInUntil === null) {
      // 이어하기의 앞 상대 대사(leadIn)는 저장하지 않는다 — 서버 위치가 뒤로 가지 않게.
      save();
    }
  }

  function goNext(): void {
    commit(advance(s.run));
  }

  /** 저절로 넘긴다. 대사 보기를 고르는 동안이면 닫을 때 넘긴다. */
  function passOn(how: 'advance' | 'end_turn'): void {
    if (s.hold) s.ear.deferred = how;
    else if (how === 'advance') goNext();
    else endTurn();
  }

  function pressNext(): void {
    if (tooSoonAfterLineChange(s.shownAt, now)) return;
    if (s.stage === 'beat') s.beatDoneAt = s.run.index;
    else if (s.stage === 'partner') goNext();
    else if (s.stage === 'mine') endTurn();
    else if (s.stage === 'monologue') {
      const chunk = nextMonoChunk(s.run);
      if (chunk) readFrom(chunk.start);
      else finishMonologue();
    }
  }

  /**
   * 멈춘 채 「그만하기」 — 여기까지로 이번 회차를 끝낸다. 내 대사를 한 줄이라도 읽었으면 연습으로 세고(완료로 보낸다), 한 줄도 못
   * 읽었으면 세지 않고 멈춘 위치만 저장해 다음에 이어 읽게 한다(10/29 정함).
   */
  function stop(): void {
    const { run } = s;
    if (run.status !== 'paused') return;
    let stopped: RunState;
    if (s.rules.monologue) {
      // 독백은 지금 문장까지만 맞춰 본다 — 아직 안 간 문장을 「빠뜨림」으로 세지 않는다. 아무것도 못 알아들었으면 지금 문장도 읽지
      // 않은 것으로 센다 — 끝 화면과 이어 읽기 카드가 같은 줄 수를 보이게(10/29).
      const upTo = monoHeard(s).trim() ? run.index : run.index - 1;
      const said = compareMonologue(upTo);
      stopped = finishMonologueRun({ ...run, endIndex: Math.max(run.startIndex - 1, Math.min(run.endIndex, upTo)) }, said);
    } else {
      stopped = stopRun(run);
    }
    // 전체 듣기는 내 배역이 없다 — 들은 대사 줄로 센다.
    const { lines, startIndex, endIndex, myRoles } = stopped;
    const read = s.rules.listenAll ? readDialogueCount(lines, startIndex, endIndex) : readMyDialogueCount(lines, startIndex, endIndex, myRoles);
    const counted = readingStopCounted(read);
    // 세지 않는 회차는 끝 화면이 센 마지막 읽은 줄 다음을 저장한다 — 이어 읽기 카드의 「K/N줄」이 끝 화면과 같아진다(10/29).
    if (!counted) effects.push({ do: 'save', body: stoppedProgressPayload(run, stopped) });
    commit(stopped, { counted, early: true });
  }

  function notify(notice: Notice): void {
    const more = notice?.kind === 'dropped' && s.notice?.kind === 'dropped' ? s.notice.count : 0;
    s.notice = notice?.kind === 'dropped' ? { kind: 'dropped', count: more + notice.count } : notice;
    if (notice) effects.push({ do: 'notice_timer', ms: NOTICE_MS });
  }

  // ── 내 차례 ──

  function timer(name: TurnTimer, ms: number | null): void {
    effects.push({ do: 'timer', name, ms });
  }

  function log(name: string, data: Record<string, string | number | boolean> = {}): void {
    // 받아쓴 글 원문은 남기지 않는다 — 글자 수만.
    effects.push({ do: 'log', name, data: { line: s.run.index, chars: s.said.length, ...data } });
  }

  /**
   * 내 차례를 끝낸다(말이 끝남·[다음]) — 그때까지의 녹음을 거둔 뒤 넘긴다(onCollected).
   *
   * 손으로 누른 [다음]도 줄을 먼저 넘기지 않는다(11/27 검토). 넘기면 ① 차례를 닫으며 마무리 중인 받아쓰기와 녹음 조각을 버리고,
   * ② 줄 넘김의 진행 저장에 그 줄의 받아쓴 글이 빠지며(마지막 줄이면 완료 판정도), ③ 상대 목소리가 인식기의 iOS 오디오 설정이
   * 재생으로 돌아오기 전에 시작된다. 대신 닫는 동안 [다음]을 「넘기는 중」으로 보여 눌린 것을 알린다.
   */
  function endTurn(): void {
    if (s.stage !== 'mine' || s.ear.closing) return;
    timer('slow', CLOSING_LABEL_DELAY_MS);
    collect('next');
  }

  function collect(then: 'next' | 'stay'): void {
    effects.push({ do: 'collect', keep: s.rules.record && !s.ear.collected });
    s.ear.closing = then;
    s.turnDone = true;
  }

  function onCollected(text: string): void {
    const then = s.ear.closing;
    s.ear.closing = null;
    s.ear.stt = false;
    s.ear.collected = true;
    s.listening = false;
    if (text.trim()) setRun(recordSaid(s.run, text));
    if (then === 'next') goNext();
    else s.note = 'limit'; // 줄은 그대로다 — [다음]으로 넘긴다.
  }

  function onOpened(ok: boolean, stt: boolean): void {
    if (s.ear.closing || s.mono.closing) return;
    s.listening = ok;
    s.ear.stt = stt;
    if (ok && s.rules.record) timer('limit', RECORDING_MAX_MS);
    if (!ok && s.stage === 'mine') s.note = 'silence'; // 마이크를 못 열었다 — 버튼으로 넘긴다
  }

  function onVad(event: VadEvent, sttFailed: boolean): void {
    // 독백의 침묵은 대부분 일부러 쉬는 연기다 — 말이 멈춰도 넘기지 않는다.
    if (s.stage !== 'mine' || s.ear.closing) return;
    if (event === 'timeout') s.note = 'silence';
    if (event === 'speech_start') {
      s.ear.shortAtEnd = false;
      timer('late', null);
      // 시트를 닫은 뒤 다시 말하기 시작했다 — 미뤄 둔 넘김은 버리고 이번 말이 끝나기를 기다린다.
      timer('again', null);
      // 끊지 않고 처음부터 다시 잰다 — 잡음이 「말 시작」으로 잡히고 말 끝은 끝내 안 오는 차례가 이 보조 넘김의 대상이다.
      armStable();
    }
    if (event !== 'speech_end' || s.rules.advance !== 'silence') return;
    // 받아쓰기가 켜져 있으면 대본 글자 수의 90% 이상 말한 뒤의 침묵만 넘긴다 — 대사 중간의 사이에 넘어가지 않게(SOMA-804). 못 미치면
    // 계속 듣는다. 음량만 재는 녹음기이거나, 인식기가 멈췄거나 오류를 냈거나 글을 하나도 못 줬으면 글자를 믿을 수 없어 침묵만으로 넘긴다.
    const target = turnText(s.run);
    const gaveUp = s.ear.sttStopped || sttFailed || !s.said.trim();
    const short = s.ear.stt && !gaveUp && !saidEnough(target, s.said);
    log(short ? 'wait_short' : 'advance', {
      stt: s.ear.stt,
      gaveUp,
      coverage: coverageOf(target, s.said),
      need: getAppConfig().reading.advanceCoverage,
    });
    timer('late', null);
    s.ear.shortAtEnd = short;
    if (short) return;
    timer('stable', null);
    passOn('end_turn');
  }

  function onSaid(text: string): void {
    if (s.stage === 'monologue') {
      s.mono.piece = text;
      s.said = monoHeard(s);
      return followMonologue();
    }
    s.said = text;
    if (s.stage !== 'mine') return;
    // 긴 대사는 받아쓴 말로 지금 읽는 문장을 옮긴다 — 독백과 같은 글자 맞추기다.
    s.sentence = liveSentence(turnSentences(turnLines(s.run).map((l) => l.text)).map((x) => x.text), text, s.sentence);
    if (s.ear.closing) return;
    // 늦게 온 글로 넘기기 전에 조금 기다린다. 그사이 글이 더 오면(다시 말하는 중) 처음부터 다시 잰다.
    if (s.ear.shortAtEnd && s.rules.advance === 'silence' && saidEnough(turnText(s.run), text)) timer('late', getAppConfig().reading.speechEndGraceMs);
    armStable();
  }

  /**
   * 말 끝(speech_end)이 오지 않아도 글이 기준을 넘긴 채 한동안 새 글이 없으면 넘긴다(11/27). 침묵 넘김 회차의 unmatched 6,514줄 중
   * 3,946줄은 글이 90% 넘게 찼는데 말 끝이 안 잡혀(잡음 등) 손으로 넘겼다. 대사 중간의 사이는 글이 기준에 못 미쳐 걸리지 않는다
   * (0.7 로 낮췄다가 「말하는 중에 넘어간다」로 되돌린 11/5). 받아쓰기 있는 침묵 넘김에서만, 새 글이 올 때마다 처음부터 잰다.
   */
  function armStable(): void {
    const on = s.rules.advance === 'silence' && s.ear.stt;
    timer('stable', on ? stableAdvanceDelay(turnText(s.run), s.said) : null);
  }

  /**
   * 인식기가 스스로 끝났거나 오류로 멈췄다. 음량·말 끝도 끊기므로 침묵은 녹음기로 이어 잰다. 이미 말이 끝났는데 글이 모자라 기다리던
   * 중이면, 더 올 글이 없으니 침묵을 한 번 더 잰 뒤 넘긴다. 독백은 그 조각을 거두고 새 조각을 연다.
   */
  function onSttEnd(): void {
    if (s.stage === 'monologue') return closePiece();
    if (s.ear.closing || s.ear.collected) return;
    s.ear.sttStopped = true;
    log('stt_end', { shortAtEnd: s.ear.shortAtEnd });
    if (s.ear.shortAtEnd) timer('late', currentVad().silenceMs);
    effects.push({ do: 'take_over' });
  }

  function onTimer(name: TurnTimer): void {
    switch (name) {
      case 'rest':
        if (s.stage === 'beat') s.beatDoneAt = s.run.index;
        else if (!s.ear.closing) {
          if (s.stage === 'mine' && s.rules.advance === 'timed') s.turnDone = true;
          passOn('advance');
        }
        return;
      case 'late':
        if (!s.ear.shortAtEnd || s.ear.closing) return;
        s.ear.shortAtEnd = false;
        log('advance_late');
        return passOn('end_turn');
      case 'stable':
        // 말 끝·늦은 넘김이 먼저 넘겼거나 시트를 연 동안 이미 미뤄 뒀으면 두 번 넘기지 않는다.
        if (s.ear.closing || s.ear.deferred) return;
        s.ear.shortAtEnd = false;
        timer('late', null);
        log('advance_stable', { coverage: coverageOf(turnText(s.run), s.said) });
        return passOn('end_turn');
      case 'limit':
        // 녹음 3분. 독백은 조각을 바꿔 이어 듣고, 대사는 녹음을 멈춘 채 [다음]을 기다린다 — 걸어 둔 넘김이 뒤에 넘기지 않게 푼다.
        if (s.stage === 'monologue') return closePiece();
        if (s.ear.closing) return;
        timer('stable', null);
        timer('late', null);
        return collect('stay');
      case 'again':
        return endTurn();
      case 'slow':
        s.slow = true;
        return;
      case 'follow':
        return followMonologue();
    }
  }

  // ── 독백 ──

  function closePiece(): void {
    if (s.mono.closing) return;
    s.mono.closing = true;
    effects.push({ do: 'collect_piece' });
  }

  function onPiece(text: string): void {
    s.mono.piece = text;
    s.mono.done = monoHeard(s);
    s.mono.piece = '';
    s.mono.closing = false;
    s.listening = false;
    if (s.mono.finishing) {
      if (s.run.status === 'done') return;
      s.mono.finishing = false;
      commit(finishMonologueRun(s.run, compareMonologue(s.run.endIndex)));
    } else if (s.stage === 'monologue') {
      open();
    }
  }

  /** 받아쓴 글로 읽는 위치를 재 강조를 옮긴다. 판정은 하지 않는다 — 넘김·녹음은 그대로다. */
  function followMonologue(): void {
    const wait = MONO_POSITION_MS - (now - s.mono.followedAt);
    timer('follow', wait > 0 ? wait : null);
    if (wait > 0 || s.mono.from === null) return;
    s.mono.followedAt = now;
    const idx = sentenceIndexes(s.run, s.mono.from);
    const pos = livePosition(textsOf(s.run, idx), monoHeard(s), Math.max(0, idx.indexOf(s.run.index)));
    if (idx[pos] !== undefined && idx[pos] !== s.run.index) commit({ ...s.run, index: idx[pos] });
  }

  /** 읽는 위치를 그 줄(지문이면 다음 대사)로 옮긴다(SOMA-934). 녹음·받아쓰기는 끊지 않는다. */
  function readFrom(index: number): void {
    const { run, stage } = s;
    if (stage !== 'monologue') return;
    let i = index;
    while (i <= run.endIndex && run.lines[i]?.type !== 'dialogue') i += 1;
    if (i <= run.endIndex && i > run.index) commit({ ...run, index: i });
  }

  /** [끝내기] — 녹음을 거두고 받아쓴 글 전체를 문장별로 맞춰 결과를 낸다(onPiece). 읽는 동안에는 판정하지 않았다. */
  function finishMonologue(): void {
    if (s.mono.closing) return;
    s.turnDone = true;
    s.mono.finishing = true;
    timer('follow', null);
    closePiece();
  }

  /** upTo 줄까지 문장별로 맞춰 결과를 남기고, 저장할 말한 것을 돌려준다. */
  function compareMonologue(upTo: number): Record<string, string> {
    const idx = sentenceIndexes(s.run, s.mono.from ?? s.run.index).filter((i) => i <= upTo);
    s.monoResult = monologueResults(idx.map((i) => s.run.lineIds[i]), textsOf(s.run, idx), monoHeard(s));
    return s.stt ? s.monoResult.said : {};
  }
}

function coverageOf(target: string, said: string): number {
  return Math.round(spokenCoverage(target, said) * 100) / 100;
}
