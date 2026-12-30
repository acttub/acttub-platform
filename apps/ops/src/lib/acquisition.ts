/** 유입: GA4 · Cloudflare · 앱 설치 · 광고. */
import { kstDate } from './days'
import { dataOf, num, pct, type SnapshotLike } from './snapshot'

export function deriveAcquisition(snapshot: SnapshotLike) {
  const funnel = dataOf(snapshot, 'funnel')
  const edge = dataOf(snapshot, 'edge')
  const app = dataOf(snapshot, 'app')
  const core = dataOf(snapshot, 'core')
  const ads = dataOf(snapshot, 'ads')
  const traffic = dataOf(snapshot, 'traffic')

  const visits = Array.isArray(funnel?.visits) ? funnel.visits : []
  const main = visits.find((row: any) => row?.host === 'acttub.com') ?? null
  const mediums = (Array.isArray(funnel?.mediums) ? funnel.mediums : [])
    .filter((row: any) => row?.host === 'acttub.com')
    .map((row: any) => ({ medium: String(row.medium), users: num(row.seven_days_users) ?? 0, sessions: num(row.seven_days_sessions) ?? 0 }))
    .sort((a: any, b: any) => b.users - a.users)

  const edgeDays: any[] = Array.isArray(edge?.days) ? edge.days : []
  const today = kstDate(snapshot.generated_at)!
  const past = edgeDays.filter((row) => row.date < today).slice(-7)
  const sum = (rows: any[], key: string) => rows.reduce((total, row) => total + (num(row?.[key]) ?? 0), 0)

  const browsers = Array.isArray(core?.device_funnel?.by_browser) ? core.device_funnel.by_browser : []
  const signupPaths = browsers
    .map((row: any) => ({ label: String(row.browser), signups: num(row.signups) ?? 0, uploaded: num(row.uploaded) ?? 0, rate: pct(num(row.uploaded), num(row.signups)) }))
    .sort((a: any, b: any) => b.signups - a.signups)

  const sideProjects = Array.isArray(traffic?.pageviews) ? traffic.pageviews : []
  return {
    ga4: main ? { users7: num(main.seven_days_users), sessions7: num(main.seven_days_sessions), usersYesterday: num(main.yesterday_users) } : null,
    mediums,
    cloudflare: past.length ? { devices7: sum(past, 'devices'), visits7: sum(past, 'visits'), downloads7: sum(past, 'downloads'), days: past } : null,
    installs: app?.installs
      ? { new7: num(app.installs.first_open_7d), removed7: num(app.installs.app_remove_7d), new28: num(app.installs.first_open_28d), platforms: Array.isArray(app.platforms) ? app.platforms : [] }
      : null,
    signupPaths,
    ads: ads ? { spend7: num(ads.totals_7d?.spend), spendAll: num(ads.totals?.spend), installsAll: num(ads.totals?.app_installs), clicksAll: num(ads.totals?.link_clicks) } : null,
    sideProjects7: sideProjects.reduce((total: number, row: any) => total + (num(row?.pageviews_7d) ?? 0), 0),
    ga4Warning: typeof funnel?.warning === 'string' ? funnel.warning : null,
  }
}
