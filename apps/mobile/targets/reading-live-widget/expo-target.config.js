/**
 * 리딩 Live Activity(잠금 화면·다이내믹 아일랜드) 위젯 확장(SOMA-802). 시작·갱신·종료는 앱의 modules/reading-live 가 한다.
 * ReadingActivityAttributes.swift 는 그 모듈과 같은 내용이어야 한다(tests/reading-live-activity.test.mjs).
 * 번들 ID: 애플 팀 이전 때 옛 '.readinglive' App ID가 옛 팀에 남아 새 팀에서 쓸 수 없어 '.readinglivewidget'로 바꿨다(1.2.1).
 * @type {import('@bacons/apple-targets/app.plugin').Config}
 */
module.exports = {
  type: 'widget',
  name: 'ReadingLiveWidget',
  displayName: 'Acttub',
  bundleIdentifier: '.readinglivewidget',
  deploymentTarget: '16.4',
  frameworks: ['SwiftUI', 'WidgetKit', 'ActivityKit', 'AppIntents'],
};
