/** 유입: GA4 · Cloudflare · 앱 설치 · 광고. */
import { kstDate } from './days'
import { by, list, sum } from './rows'
import { dataOf, num, pct, type SnapshotLike } from './snapshot'

export function deriveAcquisition(snapshot: SnapshotLike) {
  const [funnel, edge, app, core, ads, traffic] = ['funnel', 'edge', 'app', 'core', 'ads', 'traffic'].map((name) => dataOf(snapshot, name))
  const count = (value: unknown) => num(value) ?? 0
  const main = list(funnel?.visits).find((row) => row.host === 'acttub.com')
  const week = list(edge?.days).filter((row) => row.date < kstDate(snapshot.generated_at)!).slice(-7)
  return {
    ga4: { users7: num(main?.seven_days_users), sessions7: num(main?.seven_days_sessions) },
    ga4Warning: typeof funnel?.warning === 'string' ? funnel.warning : null,
    mediums: list(funnel?.mediums).filter((row) => row.host === 'acttub.com')
      .map((row) => ({ medium: String(row.medium), users: count(row.seven_days_users), sessions: count(row.seven_days_sessions) }))
      .sort(by((row) => -row.users)),
    cloudflare: week.length ? { devices7: sum(week.map((row) => count(row.devices))), downloads7: sum(week.map((row) => count(row.downloads))) } : null,
    installs: app?.installs
      ? { new7: num(app.installs.first_open_7d), removed7: num(app.installs.app_remove_7d), new28: num(app.installs.first_open_28d), platforms: list(app.platforms) }
      : null,
    signupPaths: list(core?.device_funnel?.by_browser)
      .map((row) => ({ label: String(row.browser), signups: count(row.signups), uploaded: count(row.uploaded), rate: pct(num(row.uploaded), num(row.signups)) }))
      .sort(by((row) => -row.signups)),
    ads: { spend7: num(ads?.totals_7d?.spend), spendAll: num(ads?.totals?.spend), installsAll: num(ads?.totals?.app_installs), clicksAll: num(ads?.totals?.link_clicks) },
    sideProjects7: sum(list(traffic?.pageviews).map((row) => count(row.pageviews_7d))),
  }
}
