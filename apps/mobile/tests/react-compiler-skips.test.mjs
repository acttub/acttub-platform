import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

// React Compiler(app.json 의 reactCompiler)는 바뀌지 않은 부분을 다시 그리지 않게 코드를 바꾼다. 처리할 수 없는 문법을 만나면
// 오류 없이 그 함수를 통째로 건너뛰어, 화면이 느려져도 드러나지 않는다. 그래서 건너뛰는 함수를 여기 적어 두고 늘어나면 실패시킨다.
//
// 늘었을 때 고치는 법
// - `finally` 나 `try` 안의 조건식: lib/run-task.ts 의 runTask 를 쓴다.
// - 화면이 열릴 때 한 번 도는 효과의 eslint-disable 주석: hooks/use-on-mount.ts 의 useOnMount 를 쓴다.
// - 그리는 중에 ref 를 읽거나 쓰기: 상태로 옮기거나 효과 안에서 한다.
// 줄었을 때는 아래 목록에서 그 이름을 지운다.
const SKIPPED = {
  'app/(tabs)/history.tsx': ['HistoryScreen'],
  'app/_layout.tsx': ['RootNavigator'],
  'app/challenge-entries.tsx': ['ChallengeEntriesScreen'],
  'app/challenge-play.tsx': ['ChallengePlayScreen', 'LikeBurst'],
  'app/challenge-result.tsx': ['ChallengeResultScreen'],
  'app/challenge-upload.tsx': ['ChallengeUploadScreen'],
  'app/journal.tsx': ['JournalScreen'],
  'app/line-new.tsx': ['LineNewScreen'],
  'app/memory.tsx': ['MemoryScreen'],
  'app/notice-detail.tsx': ['NoticeDetailScreen'],
  'app/notices.tsx': ['NoticesScreen'],
  'app/past-videos.tsx': ['PastVideosScreen'],
  'app/practice-group.tsx': ['PracticeGroupScreen'],
  'app/profile-name.tsx': ['ProfileNameScreen'],
  'app/reading/new.tsx': ['ReadingNew'],
  'app/reading/play.tsx': ['Play'],
  'app/reading/range.tsx': ['ReadingRange'],
  'app/reading/role-edit.tsx': ['ReadingRoleEdit'],
  'app/reading/roles.tsx': ['ReadingRoles'],
  'app/record-video.tsx': ['RecordVideoScreen'],
  'app/reminder-open.tsx': ['ReminderOpenScreen'],
  'app/report-detail.tsx': ['ReportDetailScreen'],
  'app/scene-take.tsx': ['SceneTakeScreen'],
  'app/script-cocreate.tsx': ['ScriptCocreateScreen'],
  'app/ui-preview.tsx': ['UiPreviewScreen'],
  'app/upload.tsx': ['UploadScreen'],
  'components/ad-slot.tsx': ['AdSlot'],
  'components/challenge-comments-sheet.tsx': ['ChallengeCommentsSheet'],
  'components/coach-waiting.tsx': ['CoachWaiting'],
  'components/drag-reorder.tsx': ['DragReorderList'],
  'components/entry-share-sheet.tsx': ['EntryShareSheet'],
  'components/home-hero-acty.tsx': ['HomeHeroActy'],
  'components/invite-card.tsx': ['InviteLine'],
  'components/line-edit-sheet.tsx': ['LineEditSheet'],
  'components/line-split-sheet.tsx': ['LineSplitSheet'],
  'components/monologue-name-dialog.tsx': ['MonologueNameDialog'],
  'components/native-list-ad.tsx': ['useNativeListAds'],
  'components/practice-chrome.tsx': ['SceneFoldBody'],
  'components/practice/reading-pane.tsx': ['ReadingList'],
  'components/pro-ui.tsx': ['useRewardedCoaching'],
  'components/reading-after-card.tsx': ['ReadingAfterCard'],
  'components/reading/next-step.tsx': ['ReadingNextStep'],
  'components/reading/play-done.tsx': ['ReadingDone'],
  'components/reading/sample-picker.tsx': ['useSamplePicker'],
  'components/spotlight-guide.tsx': ['SpotlightGuide', 'SpotlightHost'],
  'components/title-edit-dialog.tsx': ['TitleEditDialog'],
  'components/ui/coach-rename-dialog.tsx': ['RenameDialog'],
  'components/ui/dialog.tsx': ['useAndroidDismissed'],
  'components/ui/skeleton.tsx': ['SkeletonCards'],
  'hooks/use-cloud-voice.tsx': ['useCloudVoice'],
  'hooks/use-focus-load.ts': ['useFocusLoad'],
  'hooks/use-on-mount.ts': ['useOnMount'],
  'hooks/use-prompt-voice.ts': ['usePromptVoice'],
  'hooks/use-reading-mic.ts': ['useReadingMic'],
  'hooks/use-reading-stt.ts': ['useReadingStt'],
  'hooks/use-scene-start.ts': ['useSceneStart'],
  'hooks/use-store-purchase.ts': ['useStorePurchase'],
  'hooks/use-store-recovery.ts': ['useStoreRecovery'],
  'hooks/use-video-preview-events.ts': ['useVideoPreviewEvents'],
  'hooks/use-wait-exit.ts': ['useWaitExit'],
  'hooks/use-waiting-upload.ts': ['useWaitingUpload'],
  'lib/auth.tsx': ['AuthProvider'],
  'lib/full-screen-ad.tsx': ['useFullScreenAd'],
};

const require = createRequire(import.meta.url);
const babel = require('@babel/core');
const compiler = require.resolve('babel-plugin-react-compiler');
const root = fileURLToPath(new URL('../', import.meta.url));

function sources(dir) {
  return readdirSync(path.join(root, dir), { recursive: true })
    .filter((name) => /\.tsx?$/.test(name) && !name.endsWith('.d.ts'))
    .map((name) => path.posix.join(dir, name));
}

/** 컴파일러가 건너뛴 함수의 이름들. */
function skippedIn(code, filename) {
  const lines = code.split('\n');
  const names = new Set();
  babel.transformSync(code, {
    babelrc: false,
    configFile: false,
    code: false,
    cwd: root,
    filename: path.join(root, filename),
    parserOpts: { plugins: ['typescript', 'jsx'] },
    plugins: [
      [
        compiler,
        {
          target: '19',
          panicThreshold: 'none',
          logger: {
            logEvent(_file, event) {
              if (!['CompileError', 'CompileSkip', 'PipelineError'].includes(event.kind)) return;
              const line = lines[(event.fnLoc?.start.line ?? 1) - 1];
              names.add(/(?:function|const)\s+(\w+)/.exec(line)?.[1] ?? line.trim());
            },
          },
        },
      ],
    ],
  });
  return [...names].sort();
}

test('React Compiler 가 건너뛰는 함수가 늘지 않는다', () => {
  const now = {};
  for (const file of ['app', 'components', 'hooks', 'lib'].flatMap(sources).sort()) {
    const names = skippedIn(readFileSync(path.join(root, file), 'utf8'), file);
    if (names.length) now[file] = names;
  }
  assert.deepEqual(now, SKIPPED);
});

test('건너뛰는 문법을 실제로 알아본다', () => {
  const body = (work) => `import { useState } from 'react';
export function Screen() { const [busy, setBusy] = useState(false); const go = async () => { ${work} }; return <Row busy={busy} onPress={go} />; }`;
  assert.deepEqual(skippedIn(body('try { await send(); } finally { setBusy(false); }'), 'app/x.tsx'), ['Screen']);
  assert.deepEqual(skippedIn(body('await send(); setBusy(false);'), 'app/x.tsx'), []);
});
