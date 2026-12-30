/**
 * 유입 출처가 기록된 계정(SOMA-588). 앱은 이 기기에서 새로 가입한 계정에 Airbridge 설치 귀속을, 웹은 처음 온 UTM 을 한 번 붙인다.
 * 광고 관리자는 가입을 수로만 세므로, 여기서 가명으로 활동 원장과 이어 「그 광고로 온 사람이 무엇을 어디까지 썼는가」를 본다.
 */
import { DAY, addDays, kstDate } from './days'
import { by, list, sum, text, type Row } from './rows'
import { noLedger, usesByActor } from './signups'

const FEATURES = ['coaching', 'reading', 'challenge'] as const
export const PROGRESS_LABELS = { signup: '가입만', started: '기능 시작', completed: '1회 이상 완료', returned: '다른 날 다시 옴' }

/** Airbridge 가 출처를 특정하지 못했을 때 붙이는 값. 광고가 아니었다는 증거는 아니다. */
export const UNATTRIBUTED = 'unattributed'

/**
 * Meta 광고 측정 데이터(AMM·Install Referrer)로 귀속된 채널. Meta 약관상 이 측정 데이터를 개인과 연결하면 안 되므로
 * 배우 가명과 함께 보이는 곳에는 캠페인·광고 세트·소재 이름을 내보내지 않고 묶음 숫자로만 쓴다.
 * restricted 는 iOS 에서 Meta 귀속이 가려져 들어오는 값이라 같이 막는다.
 */
const META_CHANNELS = new Set(['facebook.business', 'facebook', 'instagram', 'meta', 'restricted'])
export const isMetaMeasuredChannel = (source: string, channel: string) => source === 'airbridge' && META_CHANNELS.has(channel.trim().toLowerCase())

type Origin = { source: string | null; channel: string | null; medium: string | null }
export const sourceKind = ({ source }: Origin) => (source === 'web_utm' ? '웹 UTM' : source === 'airbridge' ? 'Airbridge' : '미확인')
/** 채널과 매체. 웹 UTM 은 링크에 적힌 이름 그대로 보인다. */
export const channelLabel = ({ source, channel, medium }: Origin, unattributed = '미귀속 (unattributed)') =>
  `${source !== 'web_utm' && channel === UNATTRIBUTED ? unattributed : channel}${medium ? ` / ${medium}` : ''}`

type Feature = (typeof FEATURES)[number]
const perFeature = (count: (feature: Feature) => number) =>
  Object.fromEntries(FEATURES.map((feature) => [feature, count(feature)])) as Record<Feature, number>
const latest = (times: (string | null)[]) => times.filter((time) => time !== null).sort().at(-1) ?? null

function accountsOf(core: Row | null) {
  const allUses = usesByActor(core ?? {})
  return list(core?.signup_attributions).flatMap((row) => {
    const actor = text(row.actor), channel = text(row.channel)
    if (!actor || !channel) return []
    const uses = allUses.get(actor) ?? [], days = new Set(uses.flatMap((use) => use.day || []))
    const activities = uses.length, completed = uses.filter((use) => use.done).length, activeDays = days.size
    const stage: keyof typeof PROGRESS_LABELS = activeDays >= 2 ? 'returned' : completed ? 'completed' : activities ? 'started' : 'signup'
    return [{
      actor, channel, source: text(row.source) ?? 'airbridge', medium: text(row.medium), campaign: text(row.campaign), adGroup: text(row.ad_group),
      adCreative: text(row.ad_creative), platform: text(row.platform) ?? '—', signupAt: text(row.signup_at), signupDay: kstDate(text(row.signup_at)),
      stage, activities, completed, days, activeDays, lastActivityAt: latest(uses.map((use) => use.createdAt)),
      featureCounts: perFeature((feature) => uses.filter((use) => use.feature === feature).length),
    }]
  })
}
type Account = ReturnType<typeof accountsOf>[number]

/** 계정 묶음을 사람 수로 센다: 한 번이라도 쓴 사람, 끝낸 사람, 이틀 이상 온 사람, 기능마다 쓴 사람. */
export const summarize = (accounts: Account[]) => ({
  signups: accounts.length,
  used: accounts.filter((account) => account.activities).length,
  completed: accounts.filter((account) => account.completed).length,
  returned: accounts.filter((account) => account.activeDays >= 2).length,
  featureUsers: perFeature((feature) => accounts.filter((account) => account.featureCounts[feature]).length),
  activities: sum(accounts.map((account) => account.activities)),
  lastActivityAt: latest(accounts.map((account) => account.lastActivityAt)),
})

/** 칸이 없으면(서버 배포 전, 운영 API 실패) 0건으로 바꾸지 않고 unavailable 로 둔다. */
export function deriveSignupAttributions(core: Row | null, { asOfMs = Date.now(), trendDays = 14 } = {}) {
  const missing = noLedger(core, ['signup_attributions'], '(서버 배포 전일 수 있음)')
  if (missing) return { ...missing, rows: [], campaigns: [], total: 0, attributed: 0, trend: null }
  const rows = accountsOf(core), days = Array.from({ length: trendDays }, (_, index) => addDays(kstDate(asOfMs)!, index + 1 - trendDays))
  const groups = [...Map.groupBy(rows, (row) => JSON.stringify([row.source, row.channel, row.medium, row.campaign])).values()].map((accounts) => {
    const [{ source, channel, medium, campaign }] = accounts
    return { accounts, head: { source, channel, medium, campaign } }
  }).sort(by(({ head }) => Number(head.channel === UNATTRIBUTED), ({ accounts }) => -accounts.length, ({ head }) => head.campaign ?? ''))
  return {
    status: 'ready' as const, rows, total: rows.length,
    attributed: rows.filter((row) => row.source === 'web_utm' || row.channel !== UNATTRIBUTED).length,
    campaigns: groups.map(({ accounts, head }) => ({ ...head, ...summarize(accounts) })),
    /** 최근 며칠 동안 캠페인마다 그날 가입한 사람과 그날 한 번이라도 활동한 사람. */
    trend: {
      days,
      series: groups.map(({ accounts, head }) => ({
        ...head,
        signups: days.map((day) => accounts.filter((account) => account.signupDay === day).length),
        active: days.map((day) => accounts.filter((account) => account.days.has(Date.parse(day) / DAY)).length),
      })),
    },
  }
}
