/**
 * 광고(소재)마다 한 줄. Meta 광고의 지출·설치와 그 광고로 가입한 사람의 이용을 나란히 놓는다.
 *
 * Airbridge 의 캠페인·소재 이름이 Meta 의 캠페인·광고 이름과 같다는 대응(2026-10-06 실시간 로그 확인)으로 두 쪽을 잇는다.
 * - 이름이 같은 Meta 광고는 한 줄로 합친다(adCount). 이름이 안 맞거나 소재가 비어 있는 가입도 버리지 않고 따로 한 줄을 만든다.
 * - 귀속을 못 읽으면 가입 칸은 null(미확인)이지 0이 아니다.
 * - Meta 지출은 광고 전체 기간 누적이고 가입은 출처 연결 빌드 이후만 쌓이므로, 둘을 나눈 「가입당 지출」은 만들지 않는다.
 */
import { by, list, sumKnown, text, type Row } from './rows'
import { summarize, type deriveSignupAttributions } from './signup-attribution'

const clean = (value: unknown) => text(String(value ?? '').replace(/\s+/g, ' ').replace(/^Instagram 게시물:\s*/, ''))
const unique = (values: unknown[]) => [...new Set(values.map(text).filter((value) => value !== null))]
const UNREAD = { signups: null, used: null, completed: null, returned: null, featureUsers: null }

export function deriveAdCreativeTable(ads: Row | null, attribution: ReturnType<typeof deriveSignupAttributions>) {
  const attributionReady = attribution.status === 'ready'
  const metaKey = ({ campaign, creative }: { campaign: string | null; creative: string | null }) => JSON.stringify([campaign, creative])
  const metaAds = Map.groupBy(
    list(ads?.ads).map((ad) => ({ ad, campaign: clean(ad.campaign_name), creative: clean(ad.ad_name) })).filter(({ campaign, creative }) => campaign || creative), metaKey)
  const accounts = Map.groupBy(
    attribution.rows.map((account) => ({ ...account, campaign: clean(account.campaign), creative: clean(account.adCreative) })),
    (account) => account.source === 'airbridge' && metaAds.has(metaKey(account)) ? metaKey(account) : JSON.stringify([account.source, account.channel, account.medium, metaKey(account)]))

  const rows = [...new Set([...metaAds.keys(), ...accounts.keys()])].map((key) => {
    const same = metaAds.get(key) ?? [], joined = accounts.get(key) ?? []
    const { campaign, creative } = same[0] ?? joined[0], total = (name: string) => sumKnown(same.map(({ ad }) => ad[name]))
    return {
      campaign, creative, adGroups: unique(joined.map((account) => clean(account.adGroup))),
      source: joined[0]?.source ?? null, channel: joined[0]?.channel ?? null, medium: joined[0]?.medium ?? null,
      meta: same.length ? {
        adCount: same.length, statuses: unique(same.map(({ ad }) => ad.effective_status)), startTime: unique(same.map(({ ad }) => ad.start_time)).sort()[0] ?? null,
        spend: total('spend'), spend7d: total('spend_7d'), installs: total('app_installs'),
        /** 귀속을 시작한 날(수집기 ADS_ATTRIBUTION_SINCE) 이후의 Meta 설치. 가입과 같은 기간이다. */
        installsSinceAttribution: total('app_installs_since_attribution'),
      } : null,
      ...(attributionReady ? summarize(joined) : UNREAD),
    }
  }).sort(by(
    (row) => -(row.meta?.spend7d ?? -1), (row) => -(row.signups ?? 0), (row) => -(row.meta?.spend ?? -1), (row) => row.campaign ?? '', (row) => row.creative ?? ''))
  /** 최근 7일에 돈을 썼거나 가입이 있는 줄과, 그 밖의 지난 광고. */
  const isCurrent = (row: (typeof rows)[number]) => (row.meta?.spend7d ?? 0) > 0 || (row.signups ?? 0) > 0
  return { attributionReady, current: rows.filter(isCurrent), past: rows.filter((row) => !isCurrent(row)) }
}
export type AdCreativeRow = ReturnType<typeof deriveAdCreativeTable>['current'][number]
