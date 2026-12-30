/** 블로그의 이름표와 한도, 주소, 미리보기. 화면 스크립트도 쓰므로 서버 것을 불러오지 않는다. */
export const CATEGORIES = { practice: '연습법', admissions: '입시', audition: '오디션', news: '소식' }
export const APP_CTAS = { coaching: '코칭', reading: '리딩', challenge: '챌린지', none: '없음' }
export const STATUS_LABEL = { draft: '임시저장', published: '게시됨' }
export const LIMITS = { slug: 80, title: 120, summary: 160, body: 100_000 }

export const isSlug = (value: string): boolean => value.length <= LIMITS.slug && /^[a-z0-9]+(-[a-z0-9]+)*$/.test(value)
export const publicUrl = (slug: string): string => `https://acttub.com/blog/${slug}`

// ─── 미리보기용 markdown (HTML 은 모두 이스케이프, 링크·이미지는 https 만) ─────────────

const escapeHtml = (text: string): string =>
  text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;')
const safeUrl = (url: string): string | null => (/^https?:\/\/[^\s"'<>]+$/i.test(url) ? url : null)

const emphasis = (html: string): string =>
  html.replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>').replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<em>$2</em>')

/** 이미지와 링크를 한 번에 찾아 자리표(\0번호\0)로 빼 두고 끝에 되돌린다. 우리가 만든 태그를 다시 읽으면 속성이 깨진다. */
function inline(source: string): string {
  const tags: string[] = []
  const text = escapeHtml(source.replaceAll('\0', '')).replace(/!\[([^\]]*)\]\(([^)\s]+)\)|\[([^\]]+)\]\(([^)\s]+)\)/g, (_m, alt: string | undefined, src: string, label: string, link: string) => {
    const href = safeUrl((src ?? link).replace(/&amp;/g, '&'))
    if (!href) return alt ?? label
    tags.push(alt === undefined
      ? `<a href="${escapeHtml(href)}" target="_blank" rel="noopener noreferrer">${emphasis(label)}</a>`
      : `<img src="${escapeHtml(href)}" alt="${alt}">`)
    return `\0${tags.length - 1}\0`
  })
  return emphasis(text).replace(/\0(\d+)\0/g, (_m, index: string) => tags[Number(index)])
}

/** 제목(##·###)·목록(-·1.)·굵게·기울임·링크·이미지·문단만 지원한다. 그 밖의 HTML 은 글자 그대로 보인다. */
export function renderMarkdown(markdown: string): string {
  const blocks: { tag: string; lines: string[] }[] = []
  for (const line of markdown.split(/\r\n?|\n/)) {
    const [, sharps, heading] = /^(#{1,3})\s+(.+)$/.exec(line) ?? []
    const [, mark, item] = /^\s*([-*]|\d+\.)\s+(.+)$/.exec(line) ?? []
    const tag = heading ? `h${sharps.length + 1}` : item ? (mark.endsWith('.') ? 'ol' : 'ul') : line.trim() && 'p'
    // 제목은 한 줄이 한 덩이이고, 목록과 문단은 같은 것이 이어지는 동안 한 덩이다. 빈 줄은 덩이를 끊기만 한다.
    if (!heading && blocks.at(-1)?.tag === tag) blocks.at(-1)!.lines.push(item ?? line)
    else blocks.push({ tag, lines: [heading ?? item ?? line] })
  }
  return blocks.filter(({ tag }) => tag).map(({ tag, lines }) => {
    const rows = lines.map(inline)
    return `<${tag}>${tag.endsWith('l') ? rows.map((row) => `<li>${row}</li>`).join('') : rows.join('<br>')}</${tag}>`
  }).join('\n')
}
