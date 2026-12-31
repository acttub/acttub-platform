const path = require('node:path');
const expo = require('jest-expo/jest-preset');

// 앱 루트부터 맞춰 tests/components와 외부 패키지의 lib에는 React Compiler를 켜지 않는다.
// 시험 파일까지 변환하면 jest.mock 안에 컴파일러가 넣은 변수를 Jest가 거부한다.
const root = RegExp.escape(path.dirname(require.resolve('../package.json')));
const sources = String.raw`^${root}/(?:app|components|hooks|lib)/(?!.*\.(?:test|spec|d)\.tsx?$).*\.tsx?$`;
const [babel, options] = expo.transform['\\.[jt]sx?$'];
// --coverage가 실행 횟수를 세는 코드를 먼저 넣으면 컴파일러가 화면을 건너뛴다.
// Expo 프리셋에 맡기지 않고 babel-jest가 덧붙이는 커버리지 플러그인 앞에서 돌린다.
const compiler = [require.resolve('babel-plugin-react-compiler'), { target: '19', panicThreshold: 'none' }];
module.exports = {
  ...expo,
  // ESM으로만 배포되는 eventsource-parser도 Expo의 Babel 변환을 거친다.
  transformIgnorePatterns: expo.transformIgnorePatterns.map(pattern =>
    pattern.replace('/node_modules/(?!', '/node_modules/(?!eventsource-parser/|'),
  ),
  transform: {
    [sources]: [babel, { ...options, plugins: [compiler] }],
    ...expo.transform,
  },
};
