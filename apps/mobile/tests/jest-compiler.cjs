const expo = require('jest-expo/jest-preset');

// 실제 앱처럼 React Compiler를 켜서 시간이나 재생 상태가 첫 값에 고정되는지도 검사한다.
// 시험 파일까지 변환하면 jest.mock 안에 컴파일러가 넣은 변수를 Jest가 거부한다.
const compiled = [
  'app/_layout.tsx',
  'app/challenge-entries.tsx',
  'app/challenge-play.tsx',
  'app/challenge-result.tsx',
  'app/challenge-upload.tsx',
  'app/journal.tsx',
  'app/line-new.tsx',
  'app/memory.tsx',
  'app/notice-detail.tsx',
  'app/notices.tsx',
  'app/past-videos.tsx',
  'app/practice-group.tsx',
  'app/profile-name.tsx',
  'app/reading/new.tsx',
  'app/reading/play.tsx',
  'app/reading/range.tsx',
  'app/reading/role-edit.tsx',
  'app/reading/roles.tsx',
  'app/reminder-open.tsx',
  'app/report-detail.tsx',
  'components/ad-slot.tsx',
  'components/challenge-comments-sheet.tsx',
  'components/entry-share-sheet.tsx',
  'components/line-edit-sheet.tsx',
  'components/line-split-sheet.tsx',
  'components/monologue-name-dialog.tsx',
  'components/native-list-ad.tsx',
  'components/practice/reading-pane.tsx',
  'components/reading-after-card.tsx',
  'components/reading/sample-picker.tsx',
  'components/title-edit-dialog.tsx',
  'components/ui/coach-rename-dialog.tsx',
  'components/ui/dialog.tsx',
  'components/ui/skeleton.tsx',
  'hooks/use-focus-load.ts',
  'hooks/use-latest-ref.ts',
  'hooks/use-on-mount.ts',
  'hooks/use-render-snapshot.ts',
  'hooks/use-video-preview-events.ts',
  'hooks/use-wait-exit.ts',
  'lib/auth.tsx',
  'lib/full-screen-ad.tsx',
];
const paths = compiled.map((file) => file.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|');
const [babel, options] = expo.transform['\\.[jt]sx?$'];
// --coverage가 실행 횟수를 세는 코드를 먼저 넣으면 컴파일러가 화면을 건너뛴다.
// Expo 프리셋에 맡기지 않고 babel-jest가 덧붙이는 커버리지 플러그인 앞에서 돌린다.
const compiler = [require.resolve('babel-plugin-react-compiler'), { target: '19', panicThreshold: 'none' }];
module.exports = {
  ...expo,
  transform: {
    [`/(${paths})$`]: [babel, { ...options, plugins: [compiler] }],
    ...expo.transform,
  },
};
