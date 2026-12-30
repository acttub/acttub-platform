import assert from 'node:assert/strict';
import test from 'node:test';

import { decidePostHog } from '../lib/posthog.ts';

// SDK 대신 쓰는 가짜. 보낸 이벤트와 식별·녹화 상태만 흉내 낸다 — reset 은 새 익명 ID 를 주고
// 저장된 opt-in 을 지워 defaultOptIn(false)으로 돌아간다.
class FakePostHog {
  constructor(key) {
    this.key = key;
    this.optedOut = true;
    this.recording = true;
    this.anonymous = 1;
    this.distinctId = 'anon-1';
    this.sent = [];
  }
  capture(event, properties) {
    if (!this.optedOut) this.sent.push({ event, distinctId: this.distinctId, properties });
  }
  async autocapture(eventType, elements, properties) {
    if (!this.optedOut) this.sent.push({ event: '$autocapture', distinctId: this.distinctId, properties: { $event_type: eventType, elements, ...properties } });
  }
  async screen(name) {
    if (!this.optedOut) this.sent.push({ event: '$screen', distinctId: this.distinctId, properties: { $screen_name: name } });
  }
  identify(id) {
    this.distinctId = id;
  }
  reset() {
    this.anonymous += 1;
    this.distinctId = `anon-${this.anonymous}`;
    this.optedOut = true;
  }
  async optIn() {
    this.optedOut = false;
  }
  async optOut() {
    this.optedOut = true;
  }
  async startSessionRecording() {
    this.recording = true;
  }
  async stopSessionRecording() {
    this.recording = false;
  }
}

let run = 0;
async function fakeSdk() {
  const clients = [];
  globalThis.require = (name) => {
    assert.equal(name, 'posthog-react-native');
    return {
      PostHog: class extends FakePostHog {
        constructor(key, options) {
          super(key);
          this.options = options;
          clients.push(this);
        }
      },
    };
  };
  // 새로 실행한 앱처럼 모듈의 계정·화면·동의 상태를 함께 비운다.
  const { postHog: bridge } = await import(`../lib/posthog.ts?run=${++run}`);
  return { bridge, clients };
}

const ON = { on: true, key: 'phc_test' };
const OFF = { on: false };

test('decidePostHog: 운영 API·키·지금 버전의 동의가 모두 있을 때만 켠다', () => {
  const cases = [
    [{ productionApi: true, key: 'phc_test', consented: true }, { on: true, key: 'phc_test' }],
    [{ productionApi: true, key: ' phc_test\n', consented: true }, { on: true, key: 'phc_test' }],
    [{ productionApi: true, key: undefined, consented: true }, { on: false }],
    [{ productionApi: true, key: '', consented: true }, { on: false }],
    [{ productionApi: true, key: '   ', consented: true }, { on: false }],
    [{ productionApi: false, key: 'phc_test', consented: true }, { on: false }],
    [{ productionApi: true, key: 'phc_test', consented: false }, { on: false }],
  ];
  for (const [input, expected] of cases) {
    assert.deepEqual(decidePostHog(input), expected, JSON.stringify(input));
  }
});

test('PostHog: 켜기 전에는 클라이언트를 만들지 않는다 — 리플레이 네이티브 모듈이 만들자마자 녹화한다', async () => {
  const { bridge, clients } = await fakeSdk();
  bridge.sync(OFF);
  bridge.capture('before_consent');
  bridge.screen('/login');
  assert.equal(clients.length, 0);

  bridge.sync(ON);
  bridge.capture('practice_start', { kind: 'monologue' });
  assert.equal(clients.length, 1);
  assert.equal(clients[0].key, 'phc_test');
  assert.equal(clients[0].options.defaultOptIn, false);
  assert.equal(clients[0].options.enableSessionReplay, true);
  assert.deepEqual(clients[0].sent, [
    { event: 'practice_start', distinctId: 'anon-1', properties: { kind: 'monologue' } },
  ]);
});

test('PostHog: 끄면 이벤트와 녹화가 멈추고, 다시 켜면 같은 클라이언트로 이어 간다', async () => {
  const { bridge, clients } = await fakeSdk();
  bridge.sync(ON);
  bridge.sync(OFF);
  bridge.capture('while_off');
  bridge.screen('/(tabs)');
  assert.equal(clients[0].recording, false);
  assert.deepEqual(clients[0].sent, []);

  bridge.sync(ON);
  bridge.screen('/(tabs)');
  assert.equal(clients.length, 1);
  assert.equal(clients[0].recording, true);
  assert.deepEqual(clients[0].sent, [
    { event: '$screen', distinctId: 'anon-1', properties: { $screen_name: '/(tabs)' } },
  ]);
});

test('PostHog: SDK 가 던지거나 거절해도 호출자에게 번지지 않는다', async () => {
  const { bridge, clients } = await fakeSdk();
  bridge.sync(ON);
  clients[0].capture = () => {
    throw new Error('storage');
  };
  clients[0].screen = async () => {
    throw new Error('init failed');
  };
  assert.doesNotThrow(() => bridge.capture('practice_start'));
  assert.doesNotThrow(() => bridge.screen('/(tabs)'));
  // 거절이 빠져나갔으면 node --test 가 이 틱에 unhandledRejection 으로 실패시킨다.
  await new Promise((resolve) => setImmediate(resolve));
});

test('PostHog: 켜기 전에 받은 회원 번호로 만들자마자 식별한다', async () => {
  const { bridge, clients } = await fakeSdk();
  bridge.setUser('member-42');
  bridge.sync(ON);
  bridge.capture('home_view');
  assert.deepEqual(clients[0].sent, [{ event: 'home_view', distinctId: 'member-42', properties: undefined }]);
});

test('PostHog: 회원 번호를 지우면 reset 해 다음 기록이 앞 계정에 붙지 않는다', async () => {
  const { bridge, clients } = await fakeSdk();
  bridge.sync(ON);
  bridge.setUser('member-42');
  bridge.capture('a');
  bridge.setUser(null);
  bridge.capture('b');
  assert.deepEqual(clients[0].sent, [
    { event: 'a', distinctId: 'member-42', properties: undefined },
    { event: 'b', distinctId: 'anon-2', properties: undefined },
  ]);
});

test('PostHog: 게스트는 프로필을 읽을 때마다 null 이 와도 익명 ID 를 갈지 않는다', async () => {
  const { bridge, clients } = await fakeSdk();
  bridge.sync(ON);
  bridge.setUser(null);
  bridge.setUser(null);
  bridge.capture('guest_event');
  assert.deepEqual(clients[0].sent, [{ event: 'guest_event', distinctId: 'anon-1', properties: undefined }]);
});

test('PostHog: 꺼진 동안의 로그아웃도 reset 하고, 다시 켤 때 다음 사람을 익명으로 시작한다', async () => {
  const { bridge, clients } = await fakeSdk();
  bridge.sync(ON);
  bridge.setUser('member-42');
  bridge.sync(OFF);
  bridge.setUser(null);
  bridge.sync(ON);
  bridge.capture('next_person');
  assert.deepEqual(clients[0].sent, [{ event: 'next_person', distinctId: 'anon-2', properties: undefined }]);
});

test('posthog: 버튼 탭은 켜진 동안만, 지금 화면 이름과 함께 자동 수집으로 보낸다', async () => {
  const { bridge, clients } = await fakeSdk();
  const label = { memoizedProps: { children: '확인' }, return: null, child: null, sibling: null };
  const button = { memoizedProps: { onPress() {} }, return: null, child: label, sibling: null };
  label.return = button;
  const tap = { _targetInst: label, nativeEvent: { pageX: 1, pageY: 2 } };

  bridge.screen('/upload');
  bridge.touch(tap);
  assert.equal(clients[0], undefined);

  bridge.sync({ on: true, key: 'phc_test' });
  bridge.touch(tap);
  bridge.touch({ _targetInst: { memoizedProps: {}, return: null } });
  bridge.sync({ on: false });
  bridge.touch(tap);

  assert.deepEqual(clients[0].sent, [{
    event: '$autocapture',
    distinctId: 'anon-1',
    properties: {
      $event_type: 'touch',
      elements: [{ tag_name: 'Pressable', $el_text: '확인' }],
      tap_label: '확인',
      tap_label_source: 'text',
      $screen_name: '/upload',
      $touch_x: 1,
      $touch_y: 2,
    },
  }]);
});
