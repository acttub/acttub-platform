import { Lexer, Tokenizer, type Token, type Tokens } from 'marked'

// 공개 글은 CommonMark의 일부만 쓴다. Marked가 블록과 인라인을 읽는 순서와 문단 묶기를 맡고,
// 예전 글과 결과가 달라지는 문법만 여기서 좁힌다.
const bullet = /^[^\S\n]*[-*][^\S\n]+(.*)/
const numbered = /^[^\S\n]*\d+\.[^\S\n]+(.*)/

class BlogTokenizer extends Tokenizer {
  override fences(src: string): Tokens.Code | undefined {
    const match = /^```.*(?:\n(?!```)([\s\S]*?))?(?:\n```.*|$)/.exec(src)
    if (match) return { type: 'code', raw: match[0], text: match[1] ?? '' }
  }

  override text(src: string): Tokens.Text | undefined {
    const raw = this.rules.block.text.exec(src)?.[0]
    if (!raw) return
    const text = raw.trim()
    return { type: 'text', raw, text, tokens: this.lexer.inline(text) }
  }

  // 목록과 인용은 표시가 붙은 줄까지만 묶고, 그 안에서는 글자 꾸밈만 읽는다.
  override blockquote(src: string): Tokens.Blockquote | undefined {
    const raw = /^>.*(?:\n>.*)*/.exec(src)?.[0]
    if (!raw) return
    const text = raw.split('\n').map(line => line.replace(/^>\s?/, '')).join(' ')
    return { type: 'blockquote', raw, text, tokens: this.lexer.inline(text) }
  }

  override list(src: string): Tokens.List | undefined {
    const ordered = numbered.test(src)
    const row = ordered ? numbered : bullet
    const items: Tokens.ListItem[] = []
    let length = 0
    for (let match = row.exec(src); match; match = row.exec(src.slice(length))) {
      const [raw, text] = match
      items.push({ type: 'list_item', raw, text, task: false, loose: false, tokens: this.lexer.inline(text) })
      length += raw.length + 1
    }
    if (items.length) return { type: 'list', raw: src.slice(0, length - 1), ordered, items, loose: false, start: '' }
  }

  // 첫 닫는 괄호에서 끝낸다. 그림 대체 글은 원문 그대로, 링크 글자만 다시 읽는다.
  override link(src: string): Tokens.Link | Tokens.Image | undefined {
    if (!this.lexer.state.linkParenPossible) return
    const match = /^(!?)\[([^\]\n]*)\]\(([^)\s]+)\)/.exec(src)
    if (!match) return
    const [raw, image, text, href] = match
    if (image) return { type: 'image', raw, text, href, title: null, tokens: [] }
    if (text) return { type: 'link', raw, text, href, tokens: this.lexer.inlineTokens(text) }
  }

  // 강조는 별표 한 쌍이나 두 쌍까지만 쓴다. 안쪽 공백도 본문이다.
  override emStrong(src: string): Tokens.Em | Tokens.Strong | undefined {
    const match = /^(\*\*?)([^*]+)\1/.exec(src)
    if (!match) return
    const [raw, mark, text] = match
    return { type: mark === '**' ? 'strong' : 'em', raw, text, tokens: this.lexer.inlineTokens(text) }
  }
}

// 이어진 일반 줄은 Marked가 text 하나로 묶는다. 글자 꾸밈을 읽기 직전에 줄바꿈을 공백으로 잇는다.
class BlogLexer extends Lexer {
  constructor() {
    super({ gfm: false, tokenizer: new BlogTokenizer() })
    const { block, inline, other } = this.tokenizer.rules
    const off = /^(?!)/
    // Marked 기본 규칙을 직접 고치면 다른 글과 사용처까지 바뀐다.
    this.tokenizer.rules = {
      block: {
        ...block, html: off, code: off, def: off, lheading: off, paragraph: off,
        newline: /^(?:[^\S\n]*(?:\n|$))+/,
        heading: /^(#{1,6})[^\S\n]+(.*)/,
        hr: /^(?:-{3,}|\*{3,})[^\S\n]*(?=\n|$)/,
      },
      inline: {
        ...inline, tag: off, autolink: off, escape: off, reflink: off, nolink: off, br: off,
        code: /^(`)([^`]+)`/,
        text: /^.[^`!*\[]*/,
      },
      other: { ...other, endingHash: off },
    }
  }

  override inlineTokens(source: string, tokens: Token[] = []) {
    return super.inlineTokens(source.replaceAll('\n', ' '), tokens)
  }
}

type Tag = 'h2' | 'h3' | 'p' | 'ul' | 'ol' | 'li' | 'blockquote' | 'pre' | 'code' | 'hr' | 'strong' | 'em' | 'a' | 'img'
type Attributes = Partial<Record<'href' | 'rel' | 'target' | 'src' | 'alt' | 'loading' | 'className', string>>
export type BlogNode = string | { tag: Tag; attrs: Attributes; children: BlogNode[] }

// 내장 가이드도 같은 목록 모양으로 그린다.
export const blogListClass = { ul: 'list-disc space-y-2 pl-6', ol: 'list-decimal space-y-2 pl-6' }

function element(tag: Tag, children: BlogNode[], className?: string, attrs: Attributes = {}): BlogNode {
  return { tag, children, attrs: className ? { ...attrs, className } : attrs }
}

function safeUrl(url: string) {
  return !/[\u0000-\u001f\s]/.test(url) && /^(?:https?:\/\/|mailto:|\/(?!\/)|#)/i.test(url)
}

// Marked의 HTML 출력은 쓰지 않는다. 원문 HTML과 거절한 주소는 두 화면에서 모두 텍스트 노드다.
function render(token: Token): BlogNode {
  const children = 'tokens' in token ? token.tokens?.map(render) ?? [] : []
  switch (token.type) {
    case 'heading':
      return token.depth <= 2
        ? element('h2', children, 'break-keep font-black text-[#191f28] pt-8 text-2xl tracking-[-0.03em]')
        : element('h3', children, 'break-keep font-black text-[#191f28] pt-4 text-xl')
    case 'text': return token.tokens ? element('p', children) : token.raw
    case 'list': {
      const tag = token.ordered ? 'ol' : 'ul'
      const items = token.items.map((item: Tokens.ListItem) => element('li', item.tokens.map(render)))
      return element(tag, items, blogListClass[tag])
    }
    case 'blockquote': return element('blockquote', children, 'border-l-4 border-[#e5e8eb] pl-4 text-[#4e5968]')
    case 'code': return element('pre', [element('code', [token.text])], 'overflow-x-auto rounded-2xl bg-[#f2f4f6] p-4 text-sm leading-6')
    case 'hr': return element('hr', [], 'border-[#e5e8eb]')
    case 'strong': return element('strong', children, 'font-black text-[#191f28]')
    case 'em': return element('em', children)
    case 'codespan': return element('code', [token.raw.slice(1, -1)], 'rounded bg-[#f2f4f6] px-1.5 py-0.5 text-[0.9em]')
    case 'image':
      if (!safeUrl(token.href)) return token.raw
      return element('img', [], 'my-2 h-auto max-w-full rounded-2xl', { src: token.href, alt: token.text, loading: 'lazy' })
    case 'link':
      if (!safeUrl(token.href)) return token.raw
      return element('a', children, 'font-bold text-[#3182f6] underline underline-offset-4', {
        href: token.href,
        ...(/^https?:\/\//i.test(token.href) && { rel: 'noopener noreferrer nofollow', target: '_blank' }),
      })
    default: return token.raw
  }
}

export function parseBlogMarkdown(source: string): BlogNode[] {
  return new BlogLexer().lex(source.replace(/[\u2028\u2029]/g, '\n')).filter(token => token.type !== 'space').map(render)
}
