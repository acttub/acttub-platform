/** 오늘 날짜만 고정한다. 타이머는 그대로 흐른다. 올해인지에 따라 문구나 순서가 달라지는 화면 테스트가 해가 바뀌어도 같은 결과를 내게 한다. */
export function fixToday(iso: string) {
  jest.useFakeTimers({
    now: new Date(iso),
    doNotFake: [
      'hrtime', 'nextTick', 'performance', 'queueMicrotask', 'requestAnimationFrame', 'cancelAnimationFrame', 'requestIdleCallback',
      'cancelIdleCallback', 'setImmediate', 'clearImmediate', 'setInterval', 'clearInterval', 'setTimeout', 'clearTimeout',
    ],
  });
}
