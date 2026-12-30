/**
 * 기기 목소리 모델(Supertonic)을 onnxruntime-react-native 로 돌린다.
 * 원본: supertone-inc/supertonic web/helper.js (MIT). 원본은 여러 글을 한 묶음으로 만들지만 앱은 한 번에 한 줄만 만들어 묶음을 뺐다.
 * 설정, 글자표, 목소리 스타일은 파일에서 읽어 파싱한 것을 받고, 모델은 파일 경로로 연다.
 */
import { InferenceSession, Tensor } from 'onnxruntime-react-native';

const AVAILABLE_LANGS = ['en', 'ko', 'ja', 'ar', 'bg', 'cs', 'da', 'de', 'el', 'es', 'et', 'fi', 'fr', 'hi', 'hr', 'hu', 'id', 'it', 'lt', 'lv', 'nl', 'pl', 'pt', 'ro', 'ru', 'sk', 'sl', 'sv', 'tr', 'uk', 'vi', 'na'];
const EMOJI = /[\u{1F600}-\u{1F64F}\u{1F300}-\u{1F5FF}\u{1F680}-\u{1F6FF}\u{1F700}-\u{1F77F}\u{1F780}-\u{1F7FF}\u{1F800}-\u{1F8FF}\u{1F900}-\u{1F9FF}\u{1FA00}-\u{1FA6F}\u{1FA70}-\u{1FAFF}\u{2600}-\u{26FF}\u{2700}-\u{27BF}\u{1F1E6}-\u{1F1FF}]+/gu;
const SENTENCE_END = /(?<!Mr\.|Mrs\.|Ms\.|Dr\.|Prof\.|Sr\.|Jr\.|Ph\.D\.|etc\.|e\.g\.|i\.e\.|vs\.|Inc\.|Ltd\.|Co\.|Corp\.|St\.|Ave\.|Blvd\.)(?<!\b[A-Z]\.)(?<=[.!?])\s+/;

/** 글을 모델이 읽을 모양으로 다듬고 말 표시로 감싼다. */
export function preprocessText(text, lang) {
  if (!AVAILABLE_LANGS.includes(lang)) throw new Error(`Invalid language: ${lang}. Available: ${AVAILABLE_LANGS.join(', ')}`);
  let clean = text
    .normalize('NFKD')
    .replace(EMOJI, '')
    .replace(/[–—\u2010]/g, '-') // NFKD 가 U+2011 을 U+2010 으로 바꾼다
    .replace(/[“”]/g, '"')
    .replace(/[‘’`]|[ _]\u0301/g, "'") // NFKD 가 ´(U+00B4) 를 공백+U+0301 로 바꾼다
    .replace(/[_[\]|/#→←]/g, ' ')
    .replace(/[♥☆♡©\\]/g, '')
    .replaceAll('@', ' at ')
    .replaceAll('e.g.,', 'for example, ')
    .replaceAll('i.e.,', 'that is, ')
    .replace(/ ([,.!?;:'])/g, '$1')
    .replace(/"+/g, '"')
    .replace(/'+/g, "'")
    .replace(/\s+/g, ' ')
    .trim();
  if (!/[.!?;:,'"')\]}…。」』】〉》›»]$/.test(clean)) clean += '.';
  return `<${lang}>${clean}</${lang}>`;
}

/** 긴 글을 문단과 문장에서 나눠 maxLen 글자까지 묶는다. */
function chunkText(text, maxLen) {
  if (typeof text !== 'string') throw new Error(`chunkText expects a string, got ${typeof text}`);
  const chunks = [];
  for (const paragraph of text.trim().split(/\n\s*\n+/)) {
    let chunk = '';
    for (const sentence of paragraph.trim().split(SENTENCE_END)) {
      if (chunk.length + sentence.length + 1 <= maxLen) chunk += (chunk && ' ') + sentence;
      else {
        if (chunk) chunks.push(chunk.trim());
        chunk = sentence;
      }
    }
    if (chunk) chunks.push(chunk.trim());
  }
  return chunks;
}

const float32 = (data, dims) => new Tensor('float32', data, dims);
/** 한 줄뿐이라 가릴 자리가 없는 가림 값. */
const fullMask = (length) => float32(new Float32Array(length).fill(1), [1, 1, length]);

/** 평균 0, 분산 1 인 잡음(Box–Muller). */
function noise() {
  const radius = Math.sqrt(-2 * Math.log(Math.max(0.0001, Math.random())));
  return radius * Math.cos(2 * Math.PI * Math.random());
}

export class TextToSpeech {
  /** indexer 는 글자 번호에서 모델의 글자 번호를 찾는 표, sessions 는 모델 넷이다. */
  constructor(cfgs, indexer, sessions) {
    this.cfgs = cfgs;
    this.indexer = indexer;
    this.sessions = sessions;
    this.sampleRate = cfgs.ae.sample_rate;
  }

  async infer(text, lang, style, steps, speed) {
    const { durationPredictor, textEncoder, vectorEstimator, vocoder } = this.sessions;
    const { ae, ttl } = this.cfgs;
    const tagged = preprocessText(text, lang);
    // 글자표는 코드 포인트로 찾되, 기존 모델 입력은 UTF-16 한 칸마다 번호를 하나씩 보낸다.
    const ids = BigInt64Array.from({ length: tagged.length }, (_, i) => {
      const code = tagged.codePointAt(i);
      return BigInt(code < this.indexer.length ? this.indexer[code] : -1);
    });
    const input = { text_ids: new Tensor('int64', ids, [1, ids.length]), text_mask: fullMask(ids.length) };
    const { duration } = await durationPredictor.run({ ...input, style_dp: style.dp });
    const { text_emb } = await textEncoder.run({ ...input, style_ttl: style.ttl });

    const samples = Math.floor((duration.data[0] / speed) * this.sampleRate);
    const length = Math.ceil(samples / (ae.base_chunk_size * ttl.chunk_compress_factor));
    const dims = [1, ttl.latent_dim * ttl.chunk_compress_factor, length];
    const fixed = {
      text_emb,
      style_ttl: style.ttl,
      text_mask: input.text_mask,
      latent_mask: fullMask(length),
      total_step: float32(new Float32Array([steps]), [1]),
    };
    let latent = Float32Array.from({ length: dims[1] * length }, noise);
    for (let step = 0; step < steps; step++) {
      const out = await vectorEstimator.run({ ...fixed, noisy_latent: float32(latent, dims), current_step: float32(new Float32Array([step]), [1]) });
      latent = new Float32Array(out.denoised_latent.data);
    }
    return (await vocoder.run({ latent: float32(latent, dims) })).wav_tts.data;
  }

  /** 글 하나를 소리로 만든다. 길면 나눠 만들고 사이에 pause 초를 쉰다. */
  async call(text, lang, style, steps, speed = 1.05, pause = 0.3) {
    if (style.ttl.dims[0] !== 1) throw new Error('Single speaker text to speech only supports single style');
    const parts = [];
    let size = 0;
    for (const chunk of chunkText(text, lang === 'ko' || lang === 'ja' ? 120 : 300)) {
      const samples = await this.infer(chunk, lang, style, steps, speed);
      if (size) size += Math.floor(pause * this.sampleRate);
      parts.push({ samples, at: size });
      size += samples.length;
    }
    const wav = new Float32Array(size);
    for (const { samples, at } of parts) wav.set(samples, at);
    return wav;
  }
}

/** 파싱한 목소리 스타일 JSON 을 모델에 넣을 텐서로 바꾼다. */
export function loadVoiceStyle({ style_ttl, style_dp }) {
  const tensor = ({ dims, data }) => {
    const values = new Float32Array(dims[1] * dims[2]);
    values.set(data.flat(Infinity));
    return float32(values, [1, dims[1], dims[2]]);
  };
  return { ttl: tensor(style_ttl), dp: tensor(style_dp) };
}

/** 모델 파일(file:// 주소)을 연다. */
export const loadOnnx = async (path, options) => InferenceSession.create(path, options);

/** -1~1 소리를 16비트 모노 WAV 로 쓴다. */
export function writeWavFile(samples, sampleRate) {
  const size = samples.length * 2;
  const view = new DataView(new ArrayBuffer(44 + size));
  const tag = (at, name) => [...name].forEach((c, i) => view.setUint8(at + i, c.charCodeAt(0)));
  tag(0, 'RIFF');
  view.setUint32(4, 36 + size, true);
  tag(8, 'WAVEfmt ');
  view.setUint32(16, 16, true); // fmt 칸의 크기
  view.setUint16(20, 1, true); // PCM
  view.setUint16(22, 1, true); // 채널 수
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true); // 1초의 바이트 수
  view.setUint16(32, 2, true); // 한 번에 읽는 바이트 수
  view.setUint16(34, 16, true); // 소리 하나의 비트 수
  tag(36, 'data');
  view.setUint32(40, size, true);
  const pcm = new Int16Array(view.buffer, 44);
  for (let i = 0; i < samples.length; i++) pcm[i] = Math.floor(Math.max(-1, Math.min(1, samples[i])) * 32767);
  return new Uint8Array(view.buffer);
}
