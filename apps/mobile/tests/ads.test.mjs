import assert from 'node:assert/strict';
import test from 'node:test';

import {
  AD_SLOTS,
  PRODUCTION_BANNER_UNITS,
  adRequestConfigFor,
  TEST_BANNER_UNIT,
  bannerUnitFor,
  confirmReward,
  isHttpLink,
  PRODUCTION_REWARDED_UNITS,
  REWARD_CONFIRM_DELAYS_MS,
  renderableKind,
  rewardedUnitFor,
  shouldRequestSlot,
  TEST_REWARDED_UNIT,
} from '../lib/ads.ts';

test('보상형 광고(SOMA-1067) — dev·개발 빌드는 Google 테스트 단위, 운영 빌드는 운영 단위가 비어 있으면 null(버튼 숨김)', () => {
  assert.equal(rewardedUnitFor('ios', 'https://dev.acttub.com'), TEST_REWARDED_UNIT.ios);
  assert.equal(rewardedUnitFor('android', undefined), TEST_REWARDED_UNIT.android);
  assert.equal(rewardedUnitFor('android', 'https://acttub.com'), PRODUCTION_REWARDED_UNITS.android || null);
  const saved = { ...PRODUCTION_REWARDED_UNITS };
  try {
    PRODUCTION_REWARDED_UNITS.ios = '';
    assert.equal(rewardedUnitFor('ios', 'https://acttub.com'), null);
    PRODUCTION_REWARDED_UNITS.ios = 'ca-app-pub-1/2';
    assert.equal(rewardedUnitFor('ios', 'https://acttub.com'), 'ca-app-pub-1/2');
  } finally {
    Object.assign(PRODUCTION_REWARDED_UNITS, saved);
  }
});

test('지급 확인은 간격마다 묻고 확인되면 멈춘다 — 전체 약 10초, 묻기 실패는 다음 간격에 다시', async (t) => {
  assert.equal(REWARD_CONFIRM_DELAYS_MS.reduce((sum, ms) => sum + ms, 0), 10_000);
  const waited = [];
  t.mock.method(globalThis, 'setTimeout', (resolve, ms) => {
    waited.push(ms);
    resolve();
  });
  let calls = 0;
  const answers = [Promise.reject(new Error('offline')), Promise.resolve(false), Promise.resolve(true)];
  answers[0].catch(() => {});
  assert.equal(await confirmReward(() => answers[calls++]), true);
  assert.equal(calls, 3);
  assert.deepEqual(waited, [1000, 1500, 2000]);

  waited.length = 0;
  assert.equal(await confirmReward(async () => false), false);
  assert.deepEqual(waited, [...REWARD_CONFIRM_DELAYS_MS]);
});

const pick = (kind, ad = null) => ({ kind, slot: 'home_top', size: 'BANNER', width: 320, height: 50, ad });
const creative = (over) => ({ id: 'a', image_url: null, headline: null, body: null, app_path: null, advertiser_name: null, link_url: null, ...over });

test('dev·개발 빌드는 Google 테스트 단위, 운영 API 빌드만 실제 단위를 칸의 갈래대로 쓴다', () => {
  assert.equal(bannerUnitFor('home_top', 'ios', 'https://dev.acttub.com'), TEST_BANNER_UNIT.ios);
  assert.equal(bannerUnitFor('home_top', 'android', undefined), TEST_BANNER_UNIT.android);
  assert.equal(bannerUnitFor('home_top', 'android', 'https://acttub.com/'), PRODUCTION_BANNER_UNITS.browse.android);
  assert.equal(bannerUnitFor('upload_wait', 'ios', 'https://acttub.com'), PRODUCTION_BANNER_UNITS.practice.ios);
  assert.equal(bannerUnitFor('community_list_top', 'ios', 'https://acttub.com'), PRODUCTION_BANNER_UNITS.community.ios);
  // 게시판 아래에 붙이는 광고는 얇은 배너(320×50)다.
  assert.equal(AD_SLOTS.community_list_top.size, 'BANNER');
});

test('첫 사용자로 확인되면 서버에 묻지 않는다', () => {
  assert.equal(shouldRequestSlot('first'), false);
  assert.equal(shouldRequestSlot('unknown'), true);
  assert.equal(shouldRequestSlot('practiced'), true);
});

test('그릴 수 없는 응답은 비운다', () => {
  assert.equal(renderableKind(null), 'NONE');
  assert.equal(renderableKind(pick('NETWORK')), 'NETWORK');
  assert.equal(renderableKind(pick('DIRECT', creative({ image_url: 'x.png', link_url: 'https://example.com' }))), 'DIRECT');
  assert.equal(renderableKind(pick('DIRECT', creative({ image_url: 'x.png' }))), 'NONE');
  assert.equal(renderableKind(pick('DIRECT', creative({ image_url: 'x.png', link_url: 'javascript:alert(1)' }))), 'NONE');
  assert.equal(renderableKind(pick('DIRECT', creative({ link_url: 'https://example.com' }))), 'NONE');
  assert.equal(renderableKind(pick('HOUSE', creative({ headline: '챌린지', app_path: '/challenges' }))), 'HOUSE');
  assert.equal(renderableKind(pick('HOUSE', creative({ headline: '챌린지', app_path: 'https://x' }))), 'NONE');
  assert.equal(renderableKind(pick('WHAT')), 'NONE');
});

test('앱 밖으로 여는 링크는 http(s)만', () => {
  assert.equal(isHttpLink('https://example.com/a?b=1'), true);
  assert.equal(isHttpLink('http://example.com'), true);
  for (const bad of [null, undefined, '', 'ftp://x', 'javascript:alert(1)', 'example.com', 'https://a b']) assert.equal(isHttpLink(bad), false);
});

test('네이티브 모듈이 없으면(테스트·Expo Go) AdMob 초기화는 조용히 끝나고 배너 모듈은 없다', async () => {
  const { initAdMob, loadAdModule } = await import('../lib/ads-native.ts');
  await initAdMob();
  await initAdMob();
  assert.equal(loadAdModule(), null);
});

test('성인(만 19세 이상)은 등급 T, 나머지 설정은 기본', () => {
  assert.deepEqual(adRequestConfigFor('1995-03-02', '2026-10-26'), {
    maxAdContentRating: 'T',
    tagForUnderAgeOfConsent: false,
    tagForChildDirectedTreatment: false,
    requestNonPersonalizedAdsOnly: false,
  });
});

test('만 18세는 G + 미성년 표시 + 비맞춤, 아동 표시는 켜지 않는다', () => {
  assert.deepEqual(adRequestConfigFor('2008-05-01', '2026-10-26'), {
    maxAdContentRating: 'G',
    tagForUnderAgeOfConsent: true,
    tagForChildDirectedTreatment: false,
    requestNonPersonalizedAdsOnly: true,
  });
});

test('만 12세는 아동 대상 처리도 켠다, 만 13세는 켜지 않는다', () => {
  assert.equal(adRequestConfigFor('2014-10-27', '2026-10-26').tagForChildDirectedTreatment, true);
  assert.equal(adRequestConfigFor('2013-10-26', '2026-10-26').tagForChildDirectedTreatment, false);
});

test('생년월일이 없거나 형식이 틀리면 청소년 기준(아동 표시 없이)이다', () => {
  for (const value of [null, undefined, '', '19950302', 'abcd-ef-gh']) {
    assert.deepEqual(adRequestConfigFor(value, '2026-10-26'), {
      maxAdContentRating: 'G',
      tagForUnderAgeOfConsent: true,
      tagForChildDirectedTreatment: false,
      requestNonPersonalizedAdsOnly: true,
    });
  }
});

test('만 19세 경계: 19번째 생일 전날은 G, 당일부터 T', () => {
  assert.equal(adRequestConfigFor('2007-10-27', '2026-10-26').maxAdContentRating, 'G');
  assert.equal(adRequestConfigFor('2007-10-26', '2026-10-26').maxAdContentRating, 'T');
});

test('영어로 쓰는 사람에게는 한국어로 만든 직접·우리 앱 광고 대신 AdMob 으로 채운다', () => {
  const direct = pick('DIRECT', creative({ image_url: 'x.png', link_url: 'https://example.com' }));
  const house = pick('HOUSE', creative({ image_url: 'x.png', app_path: '/pro' }));
  assert.equal(renderableKind(direct, { korean: false }), 'NETWORK');
  assert.equal(renderableKind(house, { korean: false }), 'NETWORK');
  assert.equal(renderableKind(direct, { korean: true }), 'DIRECT');
  assert.equal(renderableKind(pick('NETWORK'), { korean: false }), 'NETWORK');
});

// ── 전면 광고(SOMA-1085) ─────────────────────────────────

import {
  FULL_SCREEN_GAP_MS,
  PRODUCTION_INTERSTITIAL_UNITS,
  TEST_INTERSTITIAL_UNIT,
  fullScreenDue,
  interstitialUnitFor,
} from '../lib/ads.ts';

test('전면 칸은 네 곳이고 AD_SLOTS 에도 있다(코칭 끝 coaching_done_full 포함)', () => {
  for (const slot of ['analyzing_wait_full', 'reading_done_full', 'coaching_done_full']) {
    assert.ok(slot in AD_SLOTS, slot);
  }
});

test('전면 광고 단위 — dev·개발 빌드는 Google 테스트 전면 단위, 운영 단위가 비어 있으면 띄우지 않는다', () => {
  assert.equal(interstitialUnitFor('android', 'https://dev.acttub.com'), TEST_INTERSTITIAL_UNIT.android);
  assert.equal(interstitialUnitFor('ios', undefined), TEST_INTERSTITIAL_UNIT.ios);
  const expected = PRODUCTION_INTERSTITIAL_UNITS.android || null;
  assert.equal(interstitialUnitFor('android', 'https://acttub.com'), expected);
});

test('전면 광고는 첫 사용자가 아니고 3분 안에 띄운 적이 없을 때만 서버에 묻는다', () => {
  const now = 1_000_000_000;
  assert.equal(FULL_SCREEN_GAP_MS, 3 * 60_000);
  assert.equal(fullScreenDue({ firstTime: 'practiced', lastShownAt: null, now }), true);
  assert.equal(fullScreenDue({ firstTime: 'unknown', lastShownAt: null, now }), true);
  assert.equal(fullScreenDue({ firstTime: 'first', lastShownAt: null, now }), false);
  assert.equal(fullScreenDue({ firstTime: 'practiced', lastShownAt: now - FULL_SCREEN_GAP_MS + 1, now }), false);
  assert.equal(fullScreenDue({ firstTime: 'practiced', lastShownAt: now - FULL_SCREEN_GAP_MS, now }), true);
});

import { nonPersonalizedAdsOnly, setAdRequestConfig } from '../lib/ads-native.ts';

test('전면 광고 비맞춤 여부는 마지막으로 건 나이별 요청 설정을 따른다 — 프로필을 받기 전에는 청소년 기준', async () => {
  assert.equal(nonPersonalizedAdsOnly(), true);
  await setAdRequestConfig(adRequestConfigFor('1990-01-01', '2026-11-22'));
  assert.equal(nonPersonalizedAdsOnly(), false);
  await setAdRequestConfig(adRequestConfigFor(null, '2026-11-22'));
  assert.equal(nonPersonalizedAdsOnly(), true);
});

// ── 목록 네이티브 광고(11/29) ─────────────────────────────

import {
  NATIVE_LIST_EVERY,
  NATIVE_LIST_MAX_ADS,
  PRODUCTION_NATIVE_UNITS,
  TEST_NATIVE_UNIT,
  nativeAdOrdinalAfter,
  nativeListAllowed,
  nativeUnitFor,
} from '../lib/ads.ts';

test('네이티브 광고 단위 — dev·개발 빌드는 Google 테스트 네이티브 단위, 운영 빌드는 「목록 네이티브 광고」 단위', () => {
  assert.equal(nativeUnitFor('android', 'https://dev.acttub.com'), TEST_NATIVE_UNIT.android);
  assert.equal(nativeUnitFor('ios', undefined), TEST_NATIVE_UNIT.ios);
  assert.equal(nativeUnitFor('android', 'https://acttub.com'), 'ca-app-pub-9577213564323927/6923445965');
  assert.equal(nativeUnitFor('ios', 'https://acttub.com'), 'ca-app-pub-9577213564323927/7310458774');
  const saved = { ...PRODUCTION_NATIVE_UNITS };
  try {
    PRODUCTION_NATIVE_UNITS.ios = '';
    assert.equal(nativeUnitFor('ios', 'https://acttub.com'), null);
  } finally {
    Object.assign(PRODUCTION_NATIVE_UNITS, saved);
  }
});

test('글 8개마다 그 뒤에 광고 하나 — 순번은 0부터, 상한을 넘으면 끼우지 않는다', () => {
  assert.equal(NATIVE_LIST_EVERY, 8);
  const spots = [];
  for (let i = 0; i < 64; i += 1) {
    const ordinal = nativeAdOrdinalAfter(i);
    if (ordinal !== null) spots.push([i, ordinal]);
  }
  assert.deepEqual(spots, [[7, 0], [15, 1], [23, 2], [31, 3], [39, 4]]);
  assert.equal(spots.length, NATIVE_LIST_MAX_ADS);
  assert.equal(nativeAdOrdinalAfter(0), null);
  assert.equal(nativeAdOrdinalAfter(-1), null);
  assert.equal(nativeAdOrdinalAfter(1.5), null);
  assert.equal(nativeAdOrdinalAfter(2, 3, 1), 0);
  assert.equal(nativeAdOrdinalAfter(5, 3, 1), null);
});

test('목록 광고는 무료로 확인된, 첫 사용자가 아닌 사람에게만', () => {
  assert.equal(nativeListAllowed({ firstTime: 'practiced', billing: 'free' }), true);
  assert.equal(nativeListAllowed({ firstTime: 'unknown', billing: 'free' }), true);
  assert.equal(nativeListAllowed({ firstTime: 'first', billing: 'free' }), false);
  assert.equal(nativeListAllowed({ firstTime: 'practiced', billing: 'pro' }), false);
  assert.equal(nativeListAllowed({ firstTime: 'practiced', billing: 'unknown' }), false);
});

test('광고 단위는 iOS·안드로이드와 환경·광고 종류별로 정해진 번호를 쓴다', () => {
  // 같은 종류의 배너 안에서 칸이 옮겨져도 잘못된 운영 단위로 나가지 않게 칸과 번호를 함께 고정한다.
  const banners = {
    browse: ['auditions_top', 'admissions_top', 'admission_detail_top', 'reading_tab_top', 'challenges_tab_top',
      'challenge_detail_top', 'archive_top', 'saved_videos_top', 'home_top', 'profile_top', 'settings_top',
      'notifications_top', 'line_search_top'],
    practice: ['analyzing_wait', 'voice_prepare_wait', 'upload_wait', 'coaching_done', 'challenge_upload_done',
      'analyzing_wait_full', 'reading_done_full', 'coaching_done_full'],
    community: ['community_list_top'],
  };
  assert.deepEqual(Object.values(banners).flat().sort(), Object.keys(AD_SLOTS).sort());

  const testPublisher = 'ca-app-pub-3940256099942544/';
  const livePublisher = 'ca-app-pub-9577213564323927/';
  for (const [platform, units] of Object.entries({
    ios: {
      test: ['2934735716', '4411468910', '1712485313', '3986624511'],
      live: ['1451627437', '5577074271', '7310458774'],
      browse: '1716368279', practice: '7335440742', community: '7192056232',
    },
    android: {
      test: ['6300978111', '1033173712', '5224354917', '2247696110'],
      live: ['8017035783', '9500328217', '6923445965'],
      browse: '4474393553', practice: '9961604084', community: '3029449947',
    },
  })) {
    for (const [url, live] of [[undefined, false], ['https://dev.acttub.com', false], ['https://acttub.com', true]]) {
      for (const [phase, slots] of Object.entries(banners)) {
        for (const slot of slots) {
          assert.equal(bannerUnitFor(slot, platform, url), live ? livePublisher + units[phase] : testPublisher + units.test[0]);
        }
      }
      const ids = [interstitialUnitFor, rewardedUnitFor, nativeUnitFor].map((unit) => unit(platform, url));
      assert.deepEqual(ids, live ? units.live.map((id) => livePublisher + id) : units.test.slice(1).map((id) => testPublisher + id));
    }
  }
});

test('시작 전에 고른 나이부터 설정하고 초기화 중 바뀐 나이는 초기화 뒤 적용한다', async (t) => {
  const calls = [];
  const native = await import('../lib/ads-native.ts?age');
  const before = globalThis.require;
  t.after(() => {
    if (before === undefined) delete globalThis.require;
    else globalThis.require = before;
  });
  const gate = Promise.withResolvers();
  const mobileAds = {
    setRequestConfiguration: async (config) => { calls.push(config); },
    initialize: () => { calls.push('초기화'); return gate.promise; },
  };
  globalThis.require = (name) => {
    assert.equal(name, 'react-native-google-mobile-ads');
    return { default: () => mobileAds };
  };

  const stop = native.subscribeAdMobReady(() => calls.push('구독 해제됨'));
  native.subscribeAdMobReady(() => calls.push('준비'));
  stop();
  const config = (birthday) => adRequestConfigFor(birthday, '2026-12-26');
  await native.setAdRequestConfig(config('1995-01-01'));
  assert.deepEqual(calls, []);
  const start = native.initAdMob();
  assert.equal(start, native.initAdMob());
  const changed = native.setAdRequestConfig(config('2019-12-26'));
  assert.equal(native.nonPersonalizedAdsOnly(), true);
  await Promise.resolve();
  const adult = { maxAdContentRating: 'T', tagForUnderAgeOfConsent: false, tagForChildDirectedTreatment: false };
  assert.deepEqual(calls, [adult, '초기화']);
  assert.equal(native.isAdMobReady(), false);
  gate.resolve();
  await Promise.all([start, changed]);
  assert.equal(native.isAdMobReady(), true);
  await native.setAdRequestConfig(config(null));
  assert.deepEqual(calls, [adult, '초기화', '준비',
    { maxAdContentRating: 'G', tagForUnderAgeOfConsent: true, tagForChildDirectedTreatment: true },
    { maxAdContentRating: 'G', tagForUnderAgeOfConsent: true, tagForChildDirectedTreatment: false },
  ]);
});
