/**
 * 그로스 화면 본문 HTML. 숫자를 "읽는 표"가 아니라 한눈에 보는 대시보드로 그린다.
 * 페이지(growth.astro)와 미리보기 스크립트가 같은 함수를 쓴다. 외부 문자열(광고 이름·캠페인)은 모두 escape 한다.
 */
import { MENTORING_STEP_LABELS, type MentoringAds, type MentoringReport, type MentoringRow, type MentoringStep } from './growth-mentoring'

type Ready = Extract<MentoringReport, { status: 'ready' }>
type AdsReady = Extract<MentoringAds, { status: 'ready' }>

export const esc = (v: unknown): string =>
  String(v ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;')
const n = (v: number) => v.toLocaleString('ko-KR')
const pctNum = (part: number, whole: number) => (whole > 0 ? Math.round((part / whole) * 100) : 0)
const pct = (part: number, whole: number) => (whole > 0 ? `${pctNum(part, whole)}%` : '—')
const won = (v: number | null) => (v == null ? '—' : `${n(Math.round(v))}원`)
const md = (day: string) => `${Number(day.slice(5, 7))}/${Number(day.slice(8, 10))}`

const ACTIVATION: MentoringStep[] = ['signup', 'started', 'uploaded', 'coachStarted', 'coachCompleted', 'completed']
const REPEAT: MentoringStep[] = ['repeated2', 'repeated3', 'returned']
const COHORT_COLS: MentoringStep[] = ['started', 'uploaded', 'completed', 'repeated2', 'returned']
const SHORT: Partial<Record<MentoringStep, string>> = {
  started: '종합 첫 이용', uploaded: '영상 업로드', completed: '종합 완료', repeated2: '종합 2회+', returned: '종합 다른 날',
}

function funnelRows(r: Ready, steps: MentoringStep[]) {
  const total = r.total.counts.signup
  return steps.map((s) => {
    const v = r.total.counts[s]
    const w = total > 0 ? Math.max(1.5, (v / total) * 100) : 0
    return `<div class="gm-frow${s === 'signup' ? ' is-base' : ''}">
      <span class="gm-flabel">${esc(MENTORING_STEP_LABELS[s])}</span>
      <span class="gm-ftrack"><span class="gm-fbar" style="width:${w.toFixed(1)}%"></span></span>
      <span class="gm-fval">${s === 'signup' ? `<b>${n(v)}명</b>` : `<b>${pct(v, total)}</b><small>${n(v)}명</small>`}</span>
    </div>`
  }).join('')
}

/** 가장 크게 잃는 단계를 한 줄로. */
export function headline(r: Ready): string {
  const c = r.total.counts
  if (!c.signup) return '이 기간에 가입한 사람이 없다.'
  const notStarted = c.signup - c.started
  return `가입한 ${n(c.signup)}명 중 <b>${n(notStarted)}명(${pct(notStarted, c.signup)})</b>이 코칭·리딩·챌린지 중 아무것도 시작하지 않았고, 종합 다른 날 재이용은 <b>${pct(c.returned, c.signup)}</b>(${n(c.returned)}명)이다.`
}

function kpis(r: Ready) {
  const c = r.total.counts
  const card = (label: string, value: string, sub: string, tone = '') =>
    `<div class="gm-kpi ${tone}"><span class="gm-kpi-label">${label}</span><span class="gm-kpi-value">${value}</span><span class="gm-kpi-sub">${sub}</span></div>`
  return `<div class="gm-kpis">
    ${card('가입', n(c.signup), `${md(r.from)}~${md(r.to)}`)}
    ${card('종합 첫 이용', pct(c.started, c.signup), `${n(c.started)}명이 하나라도 시작`)}
    ${card('종합 완료', pct(c.completed, c.signup), `${n(c.completed)}명 · 코칭 끝까지 ${n(c.coachCompleted)}명`)}
    ${card('종합 다른 날 재이용', pct(c.returned, c.signup), `${n(c.returned)}명`, c.signup && c.returned / c.signup < 0.1 ? 'is-bad' : '')}
  </div>`
}

function platforms(r: Ready) {
  const cols: MentoringStep[] = ['started', 'uploaded', 'completed', 'repeated2', 'returned']
  const rows = [...r.byPlatform.filter((p) => p.counts.signup > 0), r.total].map((row) => `
    <tr class="${row.key === '전체' ? 'is-total' : ''}">
      <th scope="row">${esc(row.key)}</th>
      <td class="gm-num"><b>${n(row.counts.signup)}</b></td>
      ${cols.map((s) => `<td class="gm-num"><b>${pct(row.counts[s], row.counts.signup)}</b><small>${n(row.counts[s])}</small></td>`).join('')}
    </tr>`).join('')
  return `<table class="gm-table"><thead><tr><th></th><th class="gm-num">가입</th>${cols.map((s) => `<th class="gm-num">${SHORT[s]}</th>`).join('')}</tr></thead><tbody>${rows}</tbody></table>`
}

function cohorts(r: Ready) {
  const rows = r.weekly.map((w) => `
    <tr>
      <th scope="row">${md(w.start)}~${md(w.end)}${w.partial ? '<span class="gm-tag">진행 중</span>' : ''}</th>
      <td class="gm-num"><b>${n(w.counts.signup)}</b></td>
      ${COHORT_COLS.map((s) => {
        const p = pctNum(w.counts[s], w.counts.signup)
        const a = w.counts.signup ? Math.min(0.85, 0.08 + p / 60) : 0
        return `<td class="gm-heat" style="--a:${a.toFixed(2)}"><b>${w.counts.signup ? `${p}%` : '—'}</b><small>${n(w.counts[s])}</small></td>`
      }).join('')}
    </tr>`).join('')
  return `<table class="gm-table gm-cohort"><thead><tr><th>가입 주</th><th class="gm-num">가입</th>${COHORT_COLS.map((s) => `<th class="gm-num">${SHORT[s]}</th>`).join('')}</tr></thead><tbody>${rows}</tbody></table>`
}

function retention(r: Ready) {
  const tiles = r.retention.map((x) => {
    const enough = x.eligible >= 10
    return `<div class="gm-stat">
      <span class="gm-stat-label">첫 완료 후 ${x.days}일 안 다시 이용</span>
      <span class="gm-stat-value">${enough ? pct(x.repeated, x.eligible) : '판단 보류'}</span>
      <span class="gm-stat-sub">${enough
        ? `${n(x.repeated)} / ${n(x.eligible)}명 · <b>다음 날 이후로 보면 ${pct(x.laterDay, x.eligible)}</b> (${n(x.laterDay)}명)`
        : `${x.days}일이 지난 사람이 ${n(x.eligible)}명뿐`}</span>
    </div>`
  }).join('')
  const mixTotal = r.repeatMix.reduce((s, m) => s + m.users, 0)
  const mix = mixTotal
    ? `<div class="gm-mix">${r.repeatMix.map((m, i) => `<span class="gm-mix-seg s${Math.min(i, 4)}" style="flex:${m.users}" title="${esc(m.label)} ${m.users}명"></span>`).join('')}</div>
       <ul class="gm-legend">${r.repeatMix.map((m, i) => `<li><i class="s${Math.min(i, 4)}"></i>${esc(m.label)} <b>${n(m.users)}</b></li>`).join('')}</ul>`
    : '<p class="gm-muted">종합 2회 이상 이용한 사람이 없다.</p>'
  return `<div class="gm-stats">${tiles}</div>
    <h3 class="gm-h3">종합 2회 이상 이용한 ${n(mixTotal)}명은 무엇을 반복했나</h3>${mix}`
}

function adsBlock(ads: MentoringAds) {
  if (ads.status !== 'ready') return `<p class="gm-warn">${esc(ads.reason)}</p>`
  const app = ads.rows.filter((r) => r.destination === '앱 설치' && r.installs > 0).sort((a, b) => (a.cpi ?? 1e12) - (b.cpi ?? 1e12))
  const web = ads.rows.filter((r) => r.destination === '웹 방문').sort((a, b) => b.clicks - a.clicks)
  const t = (d: '앱 설치' | '웹 방문') => ads.totals.find((x) => x.destination === d)!
  const ta = t('앱 설치'), tw = t('웹 방문')
  const maxCpi = Math.max(1, ...app.map((r) => r.cpi ?? 0))
  const appRows = app.map((r) => `
    <div class="gm-arow">
      <span class="gm-aname"><b>${esc(r.name)}</b><small>${r.start ? md(r.start) : ''}~${r.end ? md(r.end) : ''} · ${won(r.spend)} · 설치 ${n(r.installs)}</small></span>
      <span class="gm-atrack"><span class="gm-abar" style="width:${(((r.cpi ?? 0) / maxCpi) * 100).toFixed(1)}%"></span></span>
      <span class="gm-aval"><b>${won(r.cpi)}</b><small>설치당</small></span>
    </div>`).join('')
  const webRows = web.map((r) => `
    <tr><th scope="row"><b>${esc(r.name)}</b><small>${r.start ? md(r.start) : ''}~${r.end ? md(r.end) : ''}</small></th>
      <td class="gm-num">${won(r.spend)}</td><td class="gm-num"><b>${r.ctr == null ? '—' : `${(r.ctr * 100).toFixed(1)}%`}</b></td>
      <td class="gm-num"><b>${won(r.cpc)}</b></td><td class="gm-num">${n(r.clicks)}</td><td class="gm-num">${n(r.landing)}</td></tr>`).join('')
  return `
    <div class="gm-kpis gm-kpis-3">
      <div class="gm-kpi"><span class="gm-kpi-label">앱 설치 광고 ${n(ta.ads)}개</span><span class="gm-kpi-value">${won(ta.installs ? ta.spend / ta.installs : null)}</span><span class="gm-kpi-sub">설치당 · ${won(ta.spend)} · 설치 ${n(ta.installs)} (Meta 집계)</span></div>
      <div class="gm-kpi"><span class="gm-kpi-label">웹 방문 광고 ${n(tw.ads)}개</span><span class="gm-kpi-value">${won(tw.clicks ? tw.spend / tw.clicks : null)}</span><span class="gm-kpi-sub">클릭당 · ${won(tw.spend)} · CTR ${tw.impressions ? ((tw.clicks / tw.impressions) * 100).toFixed(1) : '—'}%</span></div>
      <div class="gm-kpi"><span class="gm-kpi-label">합계</span><span class="gm-kpi-value">${won(ta.spend + tw.spend)}</span><span class="gm-kpi-sub">광고 ${n(ta.ads + tw.ads)}개 · ${esc(ads.account ?? 'Meta')}</span></div>
    </div>
    ${app.length ? `<h3 class="gm-h3">앱 설치 광고 · 설치당 비용이 낮은 순 (막대가 짧을수록 싸다)</h3><div class="gm-arows">${appRows}</div>` : ''}
    ${web.length ? `<h3 class="gm-h3">웹 방문 광고 · 클릭 많은 순</h3>
      <table class="gm-table"><thead><tr><th>소재</th><th class="gm-num">비용</th><th class="gm-num">CTR</th><th class="gm-num">CPC</th><th class="gm-num">클릭</th><th class="gm-num">랜딩 도착</th></tr></thead><tbody>${webRows}</tbody></table>` : ''}
    <p class="gm-note">광고 값은 광고별 집행 전체 기간 합계다(날짜로 못 자른다). 집행 기간이 위 가입 기간과 겹치는 광고만 넣었다.</p>`
}

/** 가입이 이보다 적은 묶음의 비율은 흔들리므로 "적음" 표시를 붙인다. */
const PROFILE_SMALL = 5
const PROFILE_COLS: MentoringStep[] = ['started', 'completed', 'repeated2', 'returned']

function profileTable(title: string, rows: MentoringRow[]) {
  const body = rows.map((row) => `
    <tr><th scope="row">${esc(row.key)}${row.counts.signup < PROFILE_SMALL ? '<span class="gm-tag">적음</span>' : ''}</th>
      <td class="gm-num"><b>${n(row.counts.signup)}</b></td>
      ${PROFILE_COLS.map((s) => `<td class="gm-num"><b>${pct(row.counts[s], row.counts.signup)}</b><small>${n(row.counts[s])}</small></td>`).join('')}
    </tr>`).join('')
  return `<table class="gm-table"><thead><tr><th>${esc(title)}</th><th class="gm-num">가입</th>${PROFILE_COLS.map((s) => `<th class="gm-num">${SHORT[s]}</th>`).join('')}</tr></thead><tbody>${body}</tbody></table>`
}

/** 종합 다른 날 재이용한 사람들이 어떤 묶음에서 왔는지 한 줄로(많은 순). */
export function returnerMix(rows: MentoringRow[]): string {
  const hit = rows.filter((r) => r.counts.returned > 0).sort((a, b) => b.counts.returned - a.counts.returned)
  return hit.length ? hit.map((r) => `${esc(r.key)} <b>${n(r.counts.returned)}</b>`).join(' · ') : '없음'
}

function profiles(r: Ready) {
  const p = r.profile
  if (p.status !== 'ready') return `<p class="gm-warn">${esc(p.reason)} · 0명으로 대체하지 않음</p>`
  const total = r.total.counts.signup
  const returned = r.total.counts.returned
  return `<p class="gm-lead">가입 ${n(total)}명 중 프로필을 남긴 사람 <b>${n(p.withProfile)}명(${pct(p.withProfile, total)})</b>. 종합 다른 날 재이용한 <b>${n(returned)}명</b>은 이렇게 나뉜다.</p>
    <ul class="gm-pmix">
      <li><span>연기 경력</span>${returnerMix(p.experience)}</li>
      <li><span>목표</span>${returnerMix(p.goal)}</li>
      <li><span>방향</span>${returnerMix(p.direction)}</li>
    </ul>
    <p class="gm-sub">% = 그 묶음 가입 대비 · 작은 숫자 = 사람 수 · 가입 ${PROFILE_SMALL}명 미만 묶음은 "적음"</p>
    <div class="gm-pgrid">
      ${profileTable('연기 경력', p.experience)}
      ${profileTable('목표', p.goal)}
      ${profileTable('방향', p.direction)}
    </div>`
}

function attribution(r: Ready) {
  const c = r.coverage
  const rows = r.bySourceCampaign.map((row) => `
    <tr><th scope="row"><b>${esc(row.campaign ?? row.source)}</b><small>${esc(row.campaign ? row.source : '')} ${esc(row.platform)}</small></th>
      <td class="gm-num"><b>${n(row.counts.signup)}</b></td>
      ${(['started', 'completed', 'repeated2'] as MentoringStep[]).map((s) => `<td class="gm-num"><b>${pct(row.counts[s], row.counts.signup)}</b><small>${n(row.counts[s])}</small></td>`).join('')}
    </tr>`).join('')
  const via = c.recordedVia
  const oldNote = c.oldAppEstimated ? `, 그중 ${n(c.oldAppEstimated)}명은 추정` : ''
  return `<p class="gm-lead">출처가 기록된 가입은 <b>${n(c.recorded)}명(${pct(c.recorded, c.denominator)})</b>이다(가입 미완료 ${n(c.incomplete)}명 제외 ${n(c.denominator)}명 기준). 광고로 식별 ${n(c.identified)} · Airbridge 미귀속 ${n(c.unattributed)}.</p>
    <p class="gm-sub">앱이 채움 ${n(via.app.identified + via.app.unattributed)}(식별 ${n(via.app.identified)} · 미귀속 ${n(via.app.unattributed)}) · 서버가 채움 ${n(via.server.identified + via.server.unattributed)}(식별 ${n(via.server.identified)} · 미귀속 ${n(via.server.unattributed)}) · 웹 UTM ${n(via.web.identified + via.web.unattributed)} · 서버 조회 중 ${n(c.pending)} · 옛 앱 ${n(c.oldApp)}${oldNote} · 가입 미완료 ${n(c.incomplete)} · 웹 기록 없음 ${n(c.webUnrecorded)}</p>
    <p class="gm-lead"><b>진짜 누락 ${n(c.missing)}명</b> — 새 앱·가입 완료·기록 없음·조회 중 아님. 문제로 볼 숫자는 이것뿐이다.</p>
    <table class="gm-table"><thead><tr><th>캠페인 / 출처</th><th class="gm-num">가입</th><th class="gm-num">종합 첫 이용</th><th class="gm-num">완료</th><th class="gm-num">2회+</th></tr></thead><tbody>${rows}</tbody></table>`
}

export function renderGrowthBody(report: MentoringReport, ads: MentoringAds): string {
  if (report.status !== 'ready') return `<p class="gm-warn">${esc(report.reason)} · 0명으로 대체하지 않음</p>`
  const r = report
  return `
  <p class="gm-headline">${headline(r)}</p>
  ${kpis(r)}
  <div class="gm-grid">
    <section class="gm-card">
      <h2 class="gm-h2">② 가입 후 어디까지 가나</h2>
      <p class="gm-sub">가입 ${n(r.total.counts.signup)}명 기준 · 단계는 포함 관계가 아님(리딩은 영상 없이 끝남)</p>
      <div class="gm-funnel">${funnelRows(r, ACTIVATION)}</div>
      <h3 class="gm-h3">③ 반복</h3>
      <div class="gm-funnel">${funnelRows(r, REPEAT)}</div>
      <p class="gm-sub">첫 이용 기능: ${r.firstFeature.map((f) => `${esc(f.feature)} ${n(f.users)}명`).join(' · ') || '없음'}</p>
    </section>
    <section class="gm-card">
      <h2 class="gm-h2">플랫폼별</h2>
      <p class="gm-sub">% = 그 플랫폼 가입 대비 · 작은 숫자 = 사람 수</p>
      ${platforms(r)}
      <h2 class="gm-h2 gm-gap">주별 가입 코호트</h2>
      <p class="gm-sub">진할수록 높다 · 최근 주는 지켜본 기간이 짧아 낮게 나온다</p>
      ${cohorts(r)}
    </section>
  </div>
  <section class="gm-card">
    <h2 class="gm-h2">③ 종합 재이용</h2>
    ${retention(r)}
  </section>
  <section class="gm-card">
    <h2 class="gm-h2">④ 누가 다시 오나 · 가입 때 고른 프로필별</h2>
    ${profiles(r)}
  </section>
  <section class="gm-card">
    <h2 class="gm-h2">① Meta 광고</h2>
    ${adsBlock(ads)}
  </section>
  <section class="gm-card">
    <h2 class="gm-h2">① 광고로 온 사람은 어디까지 갔나</h2>
    ${attribution(r)}
  </section>
  <details class="gm-card gm-details">
    <summary>정의와 이 화면에 없는 것</summary>
    <ul>
      <li><b>종합</b> = 코칭·리딩·챌린지를 합친 것 · <b>종합 첫 이용</b> 셋 중 하나라도 시작 · <b>영상 업로드</b> 업로드 확정 또는 챌린지 참여작 · <b>종합 완료</b> 코치 대화 마무리·리딩 완료·챌린지 제출 · <b>종합 다른 날 재이용</b> 셋 중 무엇이든 이용한 날짜(KST)가 이틀 이상</li>
      <li>첫 완료 후 N일 재이용은 첫 완료 뒤 N일이 지난 사람만 분모에 넣는다. 10명 미만이면 판단 보류로 표시한다.</li>
      <li>팀 계정은 뺐다(팀 이메일 + OPS_TEAM_ACTORS 가명). 플랫폼은 가입 기기 기준.</li>
      <li><b>프로필별</b> 가입 화면에서 고른 연기 경력·목표·방향(지금 값 기준, 나중에 고친 값이면 고친 값). 방향은 둘 다 고르면 "매체+무대" 한 묶음. <b>프로필 없음</b> 프로필을 만들지 않은 가입(게스트 등) · <b>고르지 않음</b> 프로필은 있는데 그 칸이 비었음</li>
      <li>없음: 기간별 채널 설치 비율(GA4 첫 사용자 소스·Play 트래픽 소스), iOS 설치 경로(App Store Connect).</li>
    </ul>
  </details>`
}

/** 페이지 전용 스타일 — ops 색 변수(밝게/어둡게 모두)를 그대로 쓴다. */
export const GROWTH_VIEW_CSS = `
.gm { --gm-accent: var(--neon); --gm-soft: color-mix(in srgb, var(--neon) 18%, transparent); font-size: 13.5px; line-height: 1.5; color: var(--ink); display: grid; gap: 14px; }
.gm b { font-weight: 700; }
.gm small { display: block; color: var(--ink-sub); font-size: 12.5px; font-weight: 400; }
.gm-headline { margin: 0; font-size: 16px; line-height: 1.5; color: var(--ink); }
.gm-headline b { color: var(--bad); }
.gm-kpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 10px; }
.gm-kpi { display: grid; gap: 2px; padding: 12px 14px; background: var(--surface); border: 1px solid var(--line); border-radius: 14px; }
.gm-kpi-label { color: var(--ink-sub); font-size: 12.5px; font-weight: 600; }
.gm-kpi-value { font-size: 26px; font-weight: 750; letter-spacing: -0.02em; font-variant-numeric: tabular-nums; line-height: 1.15; }
.gm-kpi-sub { color: var(--ink-sub); font-size: 12px; }
.gm-kpi.is-bad .gm-kpi-value { color: var(--bad); }
.gm-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(420px, 1fr)); gap: 14px; align-items: start; }
.gm-card { background: var(--surface); border: 1px solid var(--line); border-radius: 14px; padding: 16px 18px; display: grid; gap: 8px; min-width: 0; }
.gm-h2 { margin: 0; font-size: 16px; font-weight: 750; letter-spacing: -0.01em; }
.gm-h2.gm-gap { margin-top: 14px; }
.gm-h3 { margin: 6px 0 0; font-size: 13.5px; font-weight: 700; color: var(--ink); }
.gm-sub, .gm-note { margin: 0; color: var(--ink-sub); font-size: 12px; }
.gm-lead { margin: 0; font-size: 13.5px; }
.gm-warn { margin: 0; padding: 12px 14px; border-radius: 10px; background: var(--warn-bg); color: var(--warn); }
.gm-muted { color: var(--ink-sub); margin: 0; }
.gm-funnel { display: grid; gap: 10px; }
.gm-frow { display: grid; grid-template-columns: 100px minmax(0, 1fr) 120px; align-items: center; gap: 10px; }
.gm-flabel { font-size: 13px; font-weight: 600; }
.gm-ftrack { height: 18px; background: var(--surface-2); border-radius: 7px; overflow: hidden; }
.gm-fbar { display: block; height: 100%; background: var(--gm-accent); border-radius: 7px; }
.gm-frow.is-base .gm-fbar { background: color-mix(in srgb, var(--ink) 22%, transparent); }
.gm-fval { text-align: right; font-variant-numeric: tabular-nums; }
.gm-fval b { font-size: 14.5px; }
.gm-fval small { display: inline; margin-left: 6px; }
#main .gm-table { font-size: 13px; line-height: 1.4; background: transparent; }
#main .gm-table th, #main .gm-table td { vertical-align: middle; }
#main .gm-table tbody th { background: transparent; color: var(--ink); }
#main .gm-table thead th { background: transparent; }
#main .gm-table td { color: var(--ink); }
#main .gm-table tbody tr:last-child th, #main .gm-table tbody tr:last-child td { border-bottom: 0; }
#main .gm-table small { display: block; color: var(--ink-sub); font-size: 12.5px; font-weight: 400; }
#main .gm-table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
#main .gm-table th, #main .gm-table td { padding: 6px 8px; border-bottom: 1px solid var(--line); text-align: left; vertical-align: middle; }
#main .gm-table thead th { font-size: 13px; color: var(--ink-sub); font-weight: 600; border-bottom: 1px solid var(--line); white-space: nowrap; }
#main .gm-table tbody th { font-size: 13px; font-weight: 600; }
#main .gm-table tbody th b { font-weight: 600; }
#main .gm-table .gm-num { text-align: right; }
#main .gm-table td b { font-size: 13.5px; }
#main .gm-table tr.is-total th, #main .gm-table tr.is-total td { border-top: 2px solid var(--line); }
#main .gm-heat { text-align: right; background: color-mix(in srgb, var(--neon) calc(var(--a) * var(--gm-heat-k, 100%)), transparent); }
html:not([data-theme='light']) .gm { --gm-heat-k: 42%; }
.gm-tag { display: inline-block; margin-left: 6px; padding: 1px 7px; border-radius: 999px; background: var(--surface-2); color: var(--ink-sub); font-size: 12px; font-weight: 600; }
.gm-stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 14px; }
.gm-stat { display: grid; gap: 2px; padding: 10px 12px; border-radius: 12px; background: var(--surface-2); }
.gm-stat-label { font-size: 12.5px; color: var(--ink-sub); font-weight: 600; }
.gm-stat-value { font-size: 22px; font-weight: 750; letter-spacing: -0.02em; font-variant-numeric: tabular-nums; }
.gm-stat-sub { font-size: 12px; color: var(--ink-sub); }
.gm-mix { display: flex; height: 22px; border-radius: 7px; overflow: hidden; gap: 2px; }
.gm-mix-seg.s0, .gm-legend i.s0 { background: var(--gm-accent); }
.gm-mix-seg.s1, .gm-legend i.s1 { background: var(--app); }
.gm-mix-seg.s2, .gm-legend i.s2 { background: var(--web); }
.gm-mix-seg.s3, .gm-legend i.s3 { background: var(--warn); }
.gm-mix-seg.s4, .gm-legend i.s4 { background: color-mix(in srgb, var(--ink) 30%, transparent); }
.gm-legend { display: flex; flex-wrap: wrap; gap: 4px 14px; margin: 0; padding: 0; list-style: none; font-size: 12.5px; }
.gm-legend i { display: inline-block; width: 10px; height: 10px; border-radius: 3px; margin-right: 6px; }
.gm-arows { display: grid; gap: 12px; }
.gm-arow { display: grid; grid-template-columns: minmax(200px, 300px) minmax(0, 1fr) 96px; align-items: center; gap: 14px; }
.gm-aname b { font-size: 13px; font-weight: 600; }
.gm-atrack { height: 18px; background: var(--surface-2); border-radius: 6px; overflow: hidden; }
.gm-abar { display: block; height: 100%; background: var(--app); border-radius: 6px; }
.gm-aval { text-align: right; font-variant-numeric: tabular-nums; }
.gm-aval b { font-size: 14px; }
.gm-pmix { display: grid; gap: 6px; margin: 0; padding: 0; list-style: none; font-size: 13px; }
.gm-pmix li span { display: inline-block; min-width: 72px; color: var(--ink-sub); font-size: 12px; font-weight: 600; }
.gm-pgrid { display: grid; grid-template-columns: repeat(auto-fit, minmax(340px, 1fr)); gap: 8px 24px; align-items: start; }
.gm-details summary { cursor: pointer; font-size: 13.5px; font-weight: 700; }
.gm-details ul { margin: 6px 0 0; padding-left: 18px; color: var(--ink-sub); font-size: 12.5px; line-height: 1.6; }
.gm-range { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 16px; justify-content: space-between; }
.gm-range-title { display: grid; gap: 2px; }
.gm-range-title h1 { margin: 0; font-size: 26px; font-weight: 800; letter-spacing: -0.02em; }
.gm-range-title span { color: var(--ink-sub); font-size: 14px; }
.gm-range-ctrl { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.gm-chip { padding: 5px 11px; border: 1px solid var(--line); border-radius: 999px; color: var(--ink); font-size: 12.5px; font-weight: 600; background: var(--surface); text-decoration: none; }
.gm-chip.on { background: var(--gm-accent); border-color: var(--gm-accent); color: var(--neon-ink); }
.gm-range-form { display: flex; gap: 6px; align-items: center; font-size: 12.5px; color: var(--ink-sub); }
.gm-range-form input { min-height: 32px; padding: 6px 10px; border: 1px solid var(--line); border-radius: 10px; background: var(--surface); color: var(--ink); font-size: 12.5px; }
.gm-range-form button { min-height: 38px; padding: 6px 14px; border: 1px solid var(--line); border-radius: 10px; background: var(--surface-2); color: var(--ink); font-weight: 700; cursor: pointer; }
@media (max-width: 720px) {
  .gm-grid { grid-template-columns: 1fr; }
  .gm-frow { grid-template-columns: 88px minmax(0, 1fr) 110px; }
  .gm-arow { grid-template-columns: 1fr 80px; } .gm-atrack { display: none; }
}
`
