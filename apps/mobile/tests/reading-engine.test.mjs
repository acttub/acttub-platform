import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { beforeEach, mock, test } from 'node:test';

// 엔진은 그대로 실행하고 파일·음성 모델·재생기 등 네이티브 경계만 대체한다.
globalThis.__readingEngineTest = { files: new Map(), players: [], calls: [], active: 0, peak: 0, gate: null };
const state = globalThis.__readingEngineTest;
const modules = {
  'expo-file-system': `const s=globalThis.__readingEngineTest;
    export const Paths={cache:'file:///cache'};
    export class File { constructor(root,name){this.uri=root+'/'+name;} get exists(){return s.files.has(this.uri);} writeSync(bytes){s.files.set(this.uri,bytes);} }`,
  'expo-audio': `const s=globalThis.__readingEngineTest;
    export async function setAudioModeAsync(){}
    export function createAudioPlayer(source){
      const p={source,duration:0,playing:false,removed:false,listener:null,
        addListener(event,listener){this.listener=listener;return {remove:()=>{this.listener=null;}};},
        play(){this.playing=true;},remove(){this.removed=true;},
        setPlaybackRate(rate,quality){this.rate=rate;this.quality=quality;}};
      s.players.push(p);return p;
    }`,
  '../../i18n.ts': `export const currentLanguage=()=> 'ko'; export const translate=k=>k;`,
  '../network': `export async function currentNetworkType(){return globalThis.__readingEngineTest.network ?? 'wifi';}`,
  './assets': `const s=globalThis.__readingEngineTest;
    export const MODEL_KINDS=['vocoder'];
    export function assetsPresent(){return !!s.present;}
    export function activeVariant(){return 'fp32';}
    export async function downloadAssets(variant,preset,onProgress){
      s.downloads=(s.downloads??0)+1;
      onProgress({phase:'download',receivedBytes:1,totalBytes:4,percent:25,etaSeconds:null});
      if(s.downloadGate) await s.downloadGate;
      if(s.downloadError) throw s.downloadError;
      onProgress({phase:'download',receivedBytes:4,totalBytes:4,percent:100,etaSeconds:0});
      return {modelPaths:{vocoder:'file:///v.onnx'},style:preset,cfgs:{},indexer:{}};
    }
    export async function downloadVoiceStyle(variant,preset){
      if(globalThis.__readingEngineTest.failPresets?.has(preset)) throw new Error('offline');
      return preset;
    }`,
  '../voice-capability.ts': `const s=globalThis.__readingEngineTest;
    export async function readAppVoiceSupport(){return s.unsupported ? {unsupported:true,noticed:false} : {unsupported:false};}`,
  './helper.native.js': `const s=globalThis.__readingEngineTest;
    export const loadOnnx=async()=>{ s.loads=(s.loads??0)+1; if(s.loadFails) throw new Error('bad model'); return { release: async()=>{ s.released=(s.released??0)+1; } }; };
    export const loadVoiceStyleFromObjects=styles=>styles[0];
    export const writeWavFile=samples=>new Uint8Array(samples);
    export class UnicodeProcessor{}
    export class TextToSpeech{
      sampleRate=24000;
      async call(text,locale,voice,steps,speed){
        s.active++;s.peak=Math.max(s.peak,s.active);s.calls.push({text,locale,voice,steps,speed});
        try { if(s.gate) await s.gate; return {wav:[1,2],duration:[5]}; }
        finally{s.active--;}
      }
    }`,
};
registerHooks({ resolve(specifier, context, next) {
  if (context.parentURL?.endsWith('/tts/engine.ts') && modules[specifier]) {
    return { url: `data:text/javascript,${encodeURIComponent(modules[specifier])}`, shortCircuit: true };
  }
  return next(specifier, context);
} });
const engine = await import('../lib/reading/tts/engine.ts');
const voiceSet = await import('../lib/reading/voice-set.ts');
const { speechScriptFileName } = await import('../lib/reading/tts/speech-file.ts');
const playbackRate = await import('../lib/reading/tts/playback-rate.ts');
const flush = () => new Promise(resolve => setImmediate(resolve));
/** 이 대본은 기기 목소리로 읽는다. */
const onDevice = Promise.resolve(true);

beforeEach(async () => {
  engine._reset();
  voiceSet._resetVoiceSet();
  state.files.clear(); state.players.length=0; state.calls.length=0; state.active=0; state.peak=0; state.gate=null;
  state.failPresets=new Set();
  state.downloads=0; state.downloadGate=null; state.downloadError=null; state.loadFails=false; state.present=false; state.network='wifi';
  state.unsupported=false;
  await engine.ensureReady();
});

test('같은 대사도 목소리·속도별로 합성하며 동일 설정의 저장본은 재사용한다', async () => {
  const first = await engine.synthesize('가지 마', 'script', 'F2');
  assert.equal(await engine.synthesize('가지 마', 'script', 'F2'), first);
  const man = await engine.synthesize('가지 마', 'script', 'M1');
  const slow = await engine.synthesize('가지 마', 'script', 'F2', { speed: 0.7 });
  assert.notEqual(first, man); assert.notEqual(first, slow);
  assert.deepEqual(state.calls.map(c => [c.voice, c.speed]), [['F2',1],['M4',1],['F2',0.7]]);
});

test('요청한 목소리를 못 받아 기본 목소리로 읽은 것은 그 목소리의 저장본으로 남기지 않는다', async () => {
  state.failPresets.add('F5');
  const fallback = await engine.synthesize('가지 마', 'script', 'F3');
  assert.equal(state.calls.at(-1).voice, 'M1');
  state.failPresets.clear();
  const real = await engine.synthesize('가지 마', 'script', 'F3');
  assert.notEqual(real, fallback);
  assert.equal(state.calls.at(-1).voice, 'F5');
  assert.equal(await engine.synthesize('가지 마', 'script', 'M2'), fallback);
  assert.equal(state.calls.length, 2);
});

test('자리는 그 자리의 기기 스타일로 읽고, 저장본 열쇠도 스타일 이름이라 옛 「M1」 저장본을 자리 M1에 다시 쓰지 않는다(SOMA-1265)', async () => {
  const old = `file:///cache/${speechScriptFileName('script', engine.keyFor('가지 마', 'M1'))}`;
  state.files.set(old, new Uint8Array(1));

  const m1 = await engine.synthesize('가지 마', 'script', 'M1');
  assert.notEqual(m1, old);
  assert.equal(m1, `file:///cache/${speechScriptFileName('script', engine.keyFor('가지 마', 'M4'))}`);
  assert.deepEqual(state.calls.map(c => c.voice), ['M4']);
  assert.equal(await engine.synthesize('가지 마', 'script', 'M2'), old);
  assert.equal(state.calls.length, 1);
});

test('서버가 준 목소리 목록이 있으면 그 자리의 기기 스타일로 읽는다', async () => {
  const slots = (g) => [1, 2, 3, 4, 5].map(n => ({ preset: `${g}${n}`, name: { ko: '이름' }, sample_url: '/s.mp3', device_style: `${g}${n}` }));
  const female = slots('F');
  const male = slots('M');
  male[0] = { ...male[0], device_style: 'M3' };
  voiceSet.rememberVoiceSet({ engine: 'cloud', female, male });

  await engine.synthesize('가지 마', 'script', 'M1');
  await engine.synthesize('가지 마', 'script', 'F3');
  assert.deepEqual(state.calls.map(c => c.voice), ['M3', 'F3']);
});

test('미리 생성 중의 즉시 요청도 모델을 동시에 실행하지 않는다', async () => {
  let release;
  state.gate = new Promise(resolve => { release=resolve; });
  const a = engine.synthesize('A', 'script', 'F1');
  const b = engine.synthesize('B', 'script', 'M2');
  await flush();
  assert.equal(state.calls.length, 1);
  release();
  await Promise.all([a,b]);
  assert.equal(state.peak, 1);
  assert.equal(state.calls.length, 2);
});

test('저장본의 길이가 아직 0이어도 완료 사건 전에는 다음 줄로 넘어가지 않는다', async () => {
  let finished=false;
  const playback=engine.play('file:///cached.wav').then(()=>{finished=true;});
  const player=state.players.at(-1);
  player.listener({isLoaded:true,didJustFinish:false,duration:5});
  await flush();
  assert.equal(finished,false);
  player.listener({isLoaded:true,didJustFinish:true,duration:5});
  await playback;
  assert.equal(finished,true);
  assert.equal(player.listener,null);
});

test('재생 중지로 대기를 풀고 합성 중 화면을 떠나면 뒤늦게 재생하지 않는다', async () => {
  const playing=engine.play('file:///cached.wav');
  const player=state.players.at(-1);
  engine.stop();
  await playing;
  assert.equal(player.removed,true);
  assert.equal(player.listener,null);
  let release;
  state.gate=new Promise(resolve=>{release=resolve;});
  const speaking=engine.speak('늦게 만들어지는 말','F1',{scriptId:'script'});
  await flush();
  engine.stop();
  release();
  await speaking;
  assert.equal(state.players.length,1);
});

test('[다음]을 연타하면 지나간 줄은 만들지 않고 도착한 줄만 만들어 튼다', async () => {
  let release;
  state.gate = new Promise(resolve => { release=resolve; });
  const lines = ['첫 줄','둘째 줄','셋째 줄','넷째 줄','다섯째 줄'];
  // 줄이 바뀔 때마다 화면은 앞 줄을 멈추고(stop) 새 줄을 읽는다(speak).
  const next = (line) => { engine.stop(); return engine.speak(line,'F1',{scriptId:'script'}); };
  const speaking = [next(lines[0])];
  await flush(); // 첫 줄은 이미 만들고 있다
  for (const line of lines.slice(1)) speaking.push(next(line));
  release();
  await flush(); await flush();
  // 만들던 첫 줄은 끊지 못하지만, 그 사이 지나간 줄(둘째~넷째)은 만들지 않는다.
  assert.deepEqual(state.calls.map(c=>c.text), ['첫 줄','다섯째 줄']);
  assert.equal(state.players.length, 1);
  state.players[0].listener({isLoaded:true,didJustFinish:true,duration:1});
  await Promise.all(speaking);
});

test('준비 진행: 먼저 시작한 준비를 나중에 온 화면도 함께 지켜보고 받기는 한 번만 한다', async () => {
  engine._reset();
  state.downloads=0;
  let release;
  state.downloadGate=new Promise(resolve=>{release=resolve;});
  const early=[]; const late=[];
  const first=engine.ensureReady(p=>early.push(p.phase));
  await flush();
  const second=engine.ensureReady(p=>late.push(p.phase));
  assert.equal(late[0],'download'); // 늦게 와도 마지막 진행부터 받는다
  release();
  await Promise.all([first,second]);
  assert.equal(state.downloads,1);
  // 불러오기는 시작(0개)과 모델을 하나 올릴 때마다 알린다(SOMA-631 퍼센트)
  const loads=2; // 가짜 assets 의 MODEL_KINDS 는 1개다
  assert.deepEqual(early,['download','download',...Array(loads).fill('load'),'ready']);
  assert.deepEqual(late,['download','download',...Array(loads).fill('load'),'ready']);
  assert.equal(engine.isReady(),true);
});

test('미리 받기: Wi-Fi 에서만 받고, 진행 중인 준비와 한 번의 받기를 나눠 쓴다', async () => {
  engine._reset(); state.downloads=0;
  state.network='cellular';
  await engine.prepareInBackground(onDevice);
  assert.equal(state.downloads,0);
  assert.equal(engine.isReady(),false);

  state.network='unknown';
  await engine.prepareInBackground(onDevice);
  assert.equal(state.downloads,0);

  state.network='wifi';
  let release;
  state.downloadGate=new Promise(resolve=>{release=resolve;});
  const prefetch=engine.prepareInBackground(onDevice);
  await flush(); await flush();
  const screen=engine.ensureReady();
  const again=engine.prepareInBackground(onDevice);
  release();
  await Promise.all([prefetch,screen,again]);
  assert.equal(state.downloads,1);
  assert.equal(engine.isReady(),true);
});

test('미리 준비: 이미 받아 둔 모델은 Wi-Fi 가 아니어도 메모리에 올리고, 첫 미리 듣기와 한 번의 로드를 나눠 쓴다(SOMA-973)', async () => {
  engine._reset(); state.downloads=0; state.loads=0;
  state.present=true;
  state.network='cellular';
  await engine.prepareInBackground(onDevice);
  assert.equal(engine.isReady(),true); // 첫 탭 전에 이미 올라가 있다
  assert.equal(state.loads,1); // 가짜 assets 의 MODEL_KINDS 는 1개다

  // 로드가 끝나기 전에 첫 미리 듣기를 눌러도(roles.tsx 의 ensureReady) 두 번 올리지 않는다
  engine._reset(); state.loads=0;
  let release;
  state.downloadGate=new Promise(resolve=>{release=resolve;});
  const prefetch=engine.prepareInBackground(onDevice);
  await flush(); await flush();
  const firstTap=engine.ensureReady();
  release();
  await Promise.all([prefetch,firstTap]);
  assert.equal(engine.isReady(),true);
  assert.equal(state.loads,1);
});

test('미리 받기: 고품질 목소리로 읽을 대본이면 새로 받지 않지만, 받아 둔 모델은 올린다', async () => {
  engine._reset(); state.downloads=0;
  await engine.prepareInBackground(Promise.resolve(false));
  assert.equal(state.downloads,0);
  assert.equal(engine.isReady(),false);

  state.present=true;
  await engine.prepareInBackground(new Promise(() => {})); // 받아 둔 기기는 서버 답을 기다리지 않는다
  assert.equal(engine.isReady(),true);
});

test('목소리를 쓰는 화면이 모두 닫히면 잠시 뒤 모델을 메모리에서 놓고, 그 전에 다시 열면 그대로 쓴다', async () => {
  state.released=0; state.loads=0;
  mock.timers.enable({ apis: ['setTimeout'] });
  try {
    const leaveRange=engine.hold();
    const leavePlay=engine.hold();
    leavePlay(); leavePlay(); // 두 번 놓아도 한 번으로 센다
    mock.timers.tick(engine.UNLOAD_AFTER_MS);
    await flush();
    assert.equal(engine.isReady(),true); // 아래 화면이 아직 붙잡고 있다

    leaveRange();
    mock.timers.tick(engine.UNLOAD_AFTER_MS-1);
    const back=engine.hold();
    mock.timers.tick(engine.UNLOAD_AFTER_MS);
    await flush();
    assert.equal(engine.isReady(),true);

    // 만드는 중이면 다 만든 뒤에 놓는다.
    let made;
    state.gate=new Promise(resolve=>{made=resolve;});
    const line=engine.synthesize('가지 마','script','F2');
    await flush();
    back();
    mock.timers.tick(engine.UNLOAD_AFTER_MS);
    await flush();
    assert.equal(state.released,0);
    made();
    assert.match(await line,/^file:/);
    await flush();
    assert.equal(engine.isReady(),false);
    assert.equal(state.released,1);
  } finally {
    mock.timers.reset();
  }
  await engine.ensureReady();
  assert.equal(engine.isReady(),true);
  assert.equal(state.loads,1);
});

test('미리 받기: 받을 때 실패는 삼킨다', async () => {
  engine._reset(); state.downloads=0;
  state.downloadError=new Error('offline');
  await engine.prepareInBackground(onDevice); // 던지지 않는다
  assert.equal(engine.isReady(),false);
});

test('미리 받기: 앱 목소리를 못 쓰는 기기로 표시됐으면 Wi-Fi 여도 받지 않고, 받아 둔 모델도 올리지 않는다', async () => {
  engine._reset(); state.downloads=0;
  state.unsupported=true;
  await engine.prepareInBackground(onDevice);
  assert.equal(state.downloads,0);
  state.present=true;
  await engine.prepareInBackground(onDevice);
  assert.equal(engine.isReady(),false);
});

test('준비 실패: 모델을 못 불러오면 model_load 로 알린다', async () => {
  engine._reset();
  state.loadFails=true;
  await assert.rejects(engine.ensureReady(), (e) => e.kind === 'model_load');
  state.loadFails=false;
  await engine.ensureReady();
  assert.equal(engine.isReady(),true);
});

test('다 재생한 재생기는 바로 놓는다 — 남겨 두면 상태 갱신이 계속 돌아 메모리가 찬다(0.1.2 안드로이드 OOM)', async () => {
  const playback = engine.play('file:///done.wav');
  const player = state.players.at(-1);
  player.listener({ isLoaded: true, didJustFinish: true, duration: 2 });
  await playback;
  await new Promise((resolve) => setTimeout(resolve, 0));
  assert.equal(player.removed, true);
  // 이미 놓은 뒤 stop() 이 와도 다시 놓지 않고 조용히 지나간다.
  engine.stop();
});

test('재생기가 실패를 알리면 기다리지 않고 playback 실패로 끝낸다', async () => {
  const playback = engine.play('file:///broken.wav');
  const player = state.players.at(-1);
  player.listener({ isLoaded: false, didJustFinish: false, playbackState: 'failed', duration: 0 });
  await assert.rejects(playback, (e) => e.kind === 'playback');
  assert.equal(player.listener, null);
});

test('재생이 밖에서 끊기면(전화·이어폰 뽑힘) 알리고, 실패가 아니라 끝난 것으로 돌아온다', async () => {
  const playing = { isLoaded: true, didJustFinish: false, playing: true, isBuffering: false, timeControlStatus: 'playing', currentTime: 1, duration: 4 };
  const cut = { ...playing, playing: false, timeControlStatus: 'paused' };
  let cuts = 0;
  const off = engine.onPlaybackCut(() => { cuts += 1; });
  try {
    const playback = engine.play('file:///line.wav');
    state.players.at(-1).listener(playing);
    state.players.at(-1).listener({ ...cut, timeControlStatus: 'waitingToPlayAtSpecifiedRate', isBuffering: true });
    assert.equal(cuts, 0, '버퍼를 채우는 중은 끊긴 것이 아니다');
    state.players.at(-1).listener(cut);
    await playback;
    assert.equal(cuts, 1);

    // 끝 무렵의 멈춤 상태는 끝난 것이다(iOS).
    let finished = false;
    const last = engine.play('file:///line.wav').then(() => { finished = true; });
    state.players.at(-1).listener(playing);
    state.players.at(-1).listener({ ...cut, currentTime: 3.9 });
    await flush();
    assert.equal(cuts, 1);
    assert.equal(finished, false);
    state.players.at(-1).listener({ ...cut, currentTime: 4, didJustFinish: true });
    await last;

    // 화면이 멈춤으로 바꾸며 stop() 을 부르면 두 번 끝내지 않는다.
    const offStop = engine.onPlaybackCut(() => engine.stop());
    const stopped = engine.play('file:///line.wav');
    state.players.at(-1).listener(playing);
    state.players.at(-1).listener(cut);
    await stopped;
    offStop();
  } finally {
    off();
  }
});

test('정해진 시간 안에 재생이 시작되지 않으면 소리 없이 갇히지 않고 playback 실패로 끝낸다', async () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  try {
    const playback = engine.play('file:///silent.wav');
    const player = state.players.at(-1);
    player.listener({ isLoaded: true, didJustFinish: false, playing: false, currentTime: 0, duration: 1.3 });
    mock.timers.tick(engine.PLAYBACK_START_TIMEOUT_MS);
    await assert.rejects(playback, (e) => e.kind === 'playback');
    assert.equal(player.listener, null);
  } finally {
    mock.timers.reset();
  }
});

test('재생이 시작됐는데 끝 사건이 오지 않으면 소리 길이와 여유 시간 뒤에 끝난 것으로 본다', async () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  try {
    let finished = false;
    const playback = engine.play('file:///no-end-event.wav').then(() => { finished = true; });
    const player = state.players.at(-1);
    player.listener({ isLoaded: true, didJustFinish: false, playing: true, currentTime: 0.2, duration: 3.7 });
    mock.timers.tick(engine.PLAYBACK_START_TIMEOUT_MS);
    await flush();
    assert.equal(finished, false);
    mock.timers.tick(3500 + engine.PLAYBACK_END_MARGIN_MS);
    await playback;
    assert.equal(finished, true);
  } finally {
    mock.timers.reset();
  }
});

test('읽는 속도(SOMA-952): 정한 속도로 높낮이를 지키며 틀고, 끝 사건이 없으면 빨라진 길이만큼만 기다린다', async () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  playbackRate.setReadingPlaybackRate(1.5);
  try {
    let finished = false;
    const playback = engine.play('file:///fast.wav').then(() => { finished = true; });
    const player = state.players.at(-1);
    assert.deepEqual([player.rate, player.quality, player.shouldCorrectPitch], [1.5, 'high', true]);
    player.listener({ isLoaded: true, didJustFinish: false, playing: true, currentTime: 0, duration: 3 });
    mock.timers.tick(2000 + engine.PLAYBACK_END_MARGIN_MS - 1);
    await flush();
    assert.equal(finished, false);
    mock.timers.tick(1);
    await playback;
    assert.equal(finished, true);
  } finally {
    playbackRate.setReadingPlaybackRate(1);
    mock.timers.reset();
  }
});

test('보통 속도면 재생기 속도를 건드리지 않는다', async () => {
  const playback = engine.play('file:///normal.wav');
  const player = state.players.at(-1);
  assert.equal(player.rate, undefined);
  player.listener({ isLoaded: true, didJustFinish: true, duration: 1 });
  await playback;
});
