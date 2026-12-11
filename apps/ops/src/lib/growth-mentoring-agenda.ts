/**
 * 그로스 화면 맨 위 "멘토링 논의" 묶음 — 10/12 윤지환 멘토 그로스 멘토링에서 함께 볼 논의 순서·10월 실험·질문.
 * 숫자 기준선은 같은 화면 아래 대시보드(운영 DB 실시간)를 쓰고, 여기에는 조회 시점이 고정된 근거만 적는다.
 * 원본 기록: Confluence 85590017 「2026-10-12 윤지환 멘토 그로스 멘토링 사전 데이터」.
 */

export const MENTORING_AGENDA_CSS = `
.gm-agenda { display: grid; gap: 10px; padding: 16px 18px; font-size: 13.5px; line-height: 1.5; }
.gm-agenda .gm-h2 { font-size: 16px; }
.gm-agenda .gm-h3 { margin: 2px 0 4px; font-size: 13.5px; }
.gm-agenda .gm-tag { font-size: 11px; }
.gm-agenda .gm-note { font-size: 12px; }
.gm-agenda-cols { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 10px; align-items: start; }
.gm-agenda ol, .gm-agenda ul { margin: 0; padding-left: 18px; display: grid; gap: 2px; }
.gm-exp { display: grid; gap: 4px; padding: 10px 12px; border-radius: 10px; background: var(--surface-2); border-left: 3px solid var(--gm-accent); }
.gm-exp.is-warn { border-left-color: var(--warn); }
.gm-exp h3 { margin: 0; font-size: 14px; font-weight: 700; }
.gm-exp p { margin: 0; }
.gm-goal { display: inline-block; padding: 2px 8px; border-radius: 6px; background: var(--gm-soft); font-weight: 600; font-size: 12.5px; }
`

export function renderMentoringAgenda(): string {
  return `
  <section class="gm-card gm-agenda" id="mentoring-1012">
    <h2 class="gm-h2">10/12 멘토링 논의 <span class="gm-tag">윤지환 멘토 · 14:00 스페이스 M1</span></h2>
    <div class="gm-agenda-cols">
      <div>
        <h3 class="gm-h3">논의 순서</h3>
        <ol>
          <li>Before 기준선 확인 (아래 대시보드)</li>
          <li>병목 두 곳 우선순위: ① 가입 → 첫 연습 ② 첫 연습 → 다른 날 다시 옴</li>
          <li>10월 실험 정하기 (팀 안: D 첫 연습 짧게 끊기)</li>
          <li>타깃: 입시생 vs 매체 지망·전문 배우 목표</li>
          <li>예산: 10월 광고 규모와 다음 예산을 여는 조건</li>
        </ol>
      </div>
      <div>
        <h3 class="gm-h3">멘토님께 물을 것</h3>
        <ul>
          <li>가입이 주 300명 정도일 때 A/B 테스트를 어떻게 돌려야 하나 (차례로 하면 11월 말까지 2~3개가 한계)</li>
          <li>소마 광고비 약 250만원을 설치 늘리기보다 실험 인원을 모으는 데 써도 되나</li>
          <li>연습 0회 가입자 10~20명 설문·인터뷰를 실험보다 먼저 해야 하나</li>
          <li>리딩과 영상 코칭 중 핵심 행동을 하나로 정해야 하나</li>
          <li>iOS 가입 다수가 출처 미기록일 때 광고 판단은 어떻게 하나</li>
        </ul>
      </div>
    </div>
    <h3 class="gm-h3">10월 실험 후보 <span class="gm-tag">초안 · 팀 판단 필요</span></h3>
    <div class="gm-agenda-cols">
      <div class="gm-exp">
        <h3>D. 첫 연습을 짧게 끊어 끝까지 가게 <span class="gm-tag">팀 선택 10/11</span></h3>
        <p>리딩 대본을 6~10줄 구간으로 나누고 첫 구간을 끝내면 완료 화면을 보여 준다. 다음 구간은 '이어서 하기'로 잇는다. 영상 코칭도 한 판을 짧게 나눈다.</p>
        <p><span class="gm-goal">성공 기준: 가입 7일 안 다른 날 재연습 (목표치는 멘토링에서)</span></p>
        <p class="gm-note">구간 완료를 완료로 세면 완료율은 저절로 오르므로 완료율은 보조 지표로만 본다.</p>
      </div>
      <div class="gm-exp">
        <h3>근거: 끝난 리딩 vs 안 끝난 리딩</h3>
        <p>끝난 100회차: 내 대사 중앙값 <b>5줄</b>, 83%가 10줄 이하.</p>
        <p>안 끝난 100회차(배우 47명): 내 대사 중앙값 <b>21줄</b>.</p>
        <p class="gm-note">ops 리딩 원본 · 팀 제외 · 10/12 12시 조회 · 끝난 판은 10/11 15시~, 안 끝난 판은 10/9 19시~ (기간 다름)</p>
      </div>
      <div class="gm-exp is-warn">
        <h3>안 끝난 리딩의 두 갈래</h3>
        <p>① 30초 안에 나감 <b>51회차(29명)</b>: 내 대사 중앙값 8줄. 대본 길이보다 시작 직후 장벽(마이크·녹음·상대역 음성·화면 이해) 의심 → 원인부터 확인.</p>
        <p>② 30초 넘게 하다 멈춤 <b>49회차(26명)</b>: 내 대사 42줄 중 11줄쯤에서 멈춤 → D가 겨냥하는 쪽.</p>
        <p class="gm-note">녹음을 끈 판은 녹음 0이어도 진행했을 수 있다(끝난 100회차 중 38회차가 녹음 0).</p>
      </div>
    </div>
  </section>`
}
