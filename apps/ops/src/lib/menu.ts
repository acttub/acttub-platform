/** 왼쪽 메뉴. `also` 는 그 메뉴에 속하지만 메뉴에는 없는 주소다. 열면 그 메뉴 줄이 켜진다. */
export type MenuItem = { href: string; label: string; icon: string; also?: string[]; count?: 'reports' | 'inquiries'; period?: true }
export type MenuGroup = { title?: string; items: MenuItem[] }

const ADS: MenuItem = { href: '/ops/app-ads', label: '광고', icon: 'image' }

export const MENU: MenuGroup[] = [
  { items: [{ href: '/ops', label: '오늘', icon: 'home', period: true }] },
  {
    title: '챙길 일',
    items: [
      { href: '/ops/reports', label: '신고', icon: 'flag', count: 'reports' },
      { href: '/ops/inquiries', label: '문의', icon: 'mail', count: 'inquiries' },
    ],
  },
  {
    title: '배우',
    items: [
      { href: '/ops/actors', label: '배우', icon: 'people' },
      { href: '/ops/subscribers', label: '구독', icon: 'card' },
      { href: '/ops/sessions', label: '기록', icon: 'video', also: ['/ops/session-rows', '/ops/advisors', '/ops/reading-sessions', '/ops/challenge-videos', '/ops/uploads'] },
    ],
  },
  {
    title: '숫자',
    items: [
      { href: '/ops/use', label: '이용', icon: 'chart', period: true, also: ['/ops/users', '/ops/coaching', '/ops/reading', '/ops/growth', '/ops/signup-72h'] },
      { href: '/ops/acquisition', label: '유입', icon: 'trend', period: true, also: ['/ops/social', '/ops/ads'] },
      { href: '/ops/feedback', label: '의견', icon: 'comment', period: true, also: ['/ops/features'] },
    ],
  },
  {
    title: '앱에 내보내기',
    items: [
      { href: '/ops/challenges', label: '챌린지', icon: 'slate' },
      { href: '/ops/posters', label: '공지', icon: 'bell' },
      ADS,
      { href: '/ops/blog', label: '블로그', icon: 'write' },
      { href: '/ops/system', label: '시스템', icon: 'settings', also: ['/ops/ai'] },
    ],
  },
]

/** 광고 담당자 주소의 메뉴. 그 주소에서 열리는 화면만 둔다(ads-host.ts). */
export const ADS_MENU: MenuGroup[] = [{ title: '앱에 내보내기', items: [ADS] }]

export const isHere = ({ href, also = [] }: MenuItem, path: string): boolean =>
  path === href || (href !== '/ops' && path.startsWith(`${href}/`)) || also.some((own) => path === own || path.startsWith(`${own}/`))
