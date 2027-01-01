/** 글쓰기. 쓰는 중인 글은 멈추면 저절로 저장하고, 게시한 글은 올리기를 눌러야 바뀐다. 저장하지 못해도 쓴 글은 화면에 남는다. */
import { addressOf, APP_CTAS, CATEGORIES, isSlug, LIMITS, NEEDED, publicUrl, readingMinutes, SLUG_HELP } from '../lib/blog'
import type { BlogPost } from '../lib/blog-admin'
import { renderMarkdown } from '../lib/blog-preview'
import { $, $$, on, onFile, post as send, postImage } from '../lib/client'
import { kstDate, kstTime } from '../lib/days'
import { toast } from '../lib/toast'
import { dateWord, josa } from '../lib/words'

type Status = BlogPost['status']
type Values = Record<'title' | 'body_markdown' | 'summary' | 'slug' | 'category' | 'app_cta' | 'cover_image_url', string>
const WAIT_MS = 1_500
/** 서버는 네 칸이 다 차야 받는다. 그때까지 새 글은 이 브라우저에 둔다. */
const KEPT = 'ops-blog-new'

const form = $<HTMLFormElement>('#post'), body = $<HTMLTextAreaElement>('[name=body_markdown]', form), slug = $<HTMLInputElement>('#slug')
const cover = $<HTMLInputElement>('[name=cover_image_url]', form), slugHelp = $('#slug-help'), state = $('[data-state]', form), failed = $('[data-failed]', form)
const read = () => Object.fromEntries([...new FormData(form)].filter(([, value]) => typeof value === 'string')) as Values
const see = (name: string, text: string) => $$(`[data-see="${name}"]`, form).forEach((element) => { element.textContent = text })

let { id = '', status = 'draft', at, from } = form.dataset as { id?: string; status?: Status; at?: string; from?: string }
/** 마지막으로 저장한 글. 지금 글과 다르면 아직 저장하지 않은 것이 있다. */
let saved = JSON.stringify(read())
let taken = '' // 다른 글이 쓰고 있다고 들은 주소
let timer: ReturnType<typeof setTimeout> | undefined
const changed = () => JSON.stringify(read()) !== saved

function say(text: string, bad = false): void {
  state.textContent = text
  state.classList.toggle('bad', bad)
}
/** 저장했거나 게시한 때. */
function sayWhen(): void {
  if (!at) return say('')
  const today = kstDate(at) === kstDate(Date.now())
  const when = today ? kstTime(at)! : dateWord(at)
  say(status === 'published' ? `게시됨 · ${when}` : `${when}에 저장됨`)
}

const badSlug = (value: string) => value && !isSlug(value) ? SLUG_HELP : value && value === taken ? '다른 글이 쓰고 있는 주소예요. 다른 주소로 바꿔 주세요.' : ''
/** 아직 서버에 보낼 수 없으면 무엇을 적어야 하는지. */
function missing(values: Values): string {
  const empty = Object.entries(NEEDED).filter(([name]) => !values[name as keyof Values].trim()).map(([, name]) => name)
  if (empty.length) return `${josa(empty.join(', '), '을', '를')} 적으면 저장돼요`
  return badSlug(values.slug.trim()) && '주소를 고치면 저장돼요'
}

function show(): void {
  const values = read(), address = values.slug.trim(), wrong = badSlug(address)
  const live = status === 'published'
  slug.setAttribute('aria-invalid', String(!!wrong))
  slugHelp.className = wrong ? 'wrong' : 'help'
  slugHelp.textContent = wrong || (live && address !== form.dataset.slug ? '주소를 바꾸면 전에 나눈 링크는 열리지 않아요' : addressOf(address || '…'))
  see('title', values.title.trim() || '제목이 여기에 보여요')
  see('summary', values.summary.trim() || '검색에 보일 한 줄이 여기에 보여요')
  const picture = $<HTMLImageElement>('.drop img', form)
  picture.hidden = $('[data-cover-off]', form).hidden = !values.cover_image_url
  if (values.cover_image_url) picture.src = publicUrl(values.cover_image_url)
  $('[data-save=draft]', form).hidden = !live
  $('[data-save=published]', form).textContent = live ? '고친 내용 올리기' : '게시하기'
}

function edited(): void {
  show()
  clearTimeout(timer)
  if (!changed()) return sayWhen()
  if (status === 'published') return say('고친 내용을 아직 올리지 않았어요')
  const values = read()
  if (!id) try { localStorage.setItem(KEPT, JSON.stringify(values)) } catch {}
  const need = missing(values)
  if (need) return say(need)
  timer = setTimeout(() => save('draft'), WAIT_MS)
}

let line: Promise<unknown> = Promise.resolve()
/** 앞의 저장이 끝난 뒤에 보낸다. 새 글이 두 번 만들어지지 않게 한다. */
const save = (to: Status) => (line = line.then(() => store(to)))
async function store(to: Status): Promise<void> {
  clearTimeout(timer)
  const values = read(), text = JSON.stringify(values), before = status
  if (to === before && id && text === saved && failed.hidden) return sayWhen()
  say(to === 'published' ? '올리고 있어요…' : '저장하고 있어요…')
  try {
    const { post }: { post: BlogPost } = await send('/ops/blog.json', '저장하지 못했어요.', { ...values, id, status: to })
    if (!id) {
      history.replaceState(null, '', `/ops/blog/${post.id}`)
      try { localStorage.removeItem(KEPT) } catch {}
    }
    ;({ id, status } = post)
    saved = text
    from = post.published_at ?? undefined
    at = (to === 'published' && before !== 'published' ? post.published_at : post.updated_at) ?? new Date().toISOString()
    form.dataset.slug = post.slug
    failed.hidden = true
    sayWhen()
    if (to === 'published') toast(before === 'published' ? '고친 내용을 올렸어요' : '글을 게시했어요', { label: '글 보기', run: () => window.open(publicUrl(`/blog/${post.slug}`), '_blank', 'noopener') })
    else if (before === 'published') toast('글을 내렸어요', { label: '되돌리기', run: () => save('published') })
    if (changed()) edited() // 보내는 동안 더 쓴 것
    else show()
  } catch (error) {
    const { message, status: code } = error as Error & { status?: number }
    if (code === 422 && message.includes('쓰고 있는 주소')) {
      taken = values.slug.trim()
      say('주소를 고치면 저장돼요', true)
      show()
      if (to === 'published') slug.focus()
      return
    }
    say('저장하지 못함', true)
    $('span', failed).textContent = `${code ? message : '저장하지 못했어요.'} 쓴 글은 이 화면에 남아 있어요.`
    failed.hidden = false
    $('button', failed).onclick = () => save(to)
  }
}

form.addEventListener('submit', (event) => event.preventDefault())
form.addEventListener('input', edited)
on<HTMLButtonElement>('[data-save]', 'click', async (button) => {
  const to = button.dataset.save as Status
  write(true)
  if (!form.reportValidity()) return
  if (badSlug(slug.value.trim())) return slug.focus()
  button.disabled = true
  await save(to)
  button.disabled = false
})
on<HTMLTextAreaElement>('[name=title]', 'keydown', (_, event) => {
  const key = event as KeyboardEvent
  if (key.key !== 'Enter' || key.isComposing) return
  key.preventDefault() // 제목은 한 줄이다.
  body.focus()
})
slug.addEventListener('input', () => { slug.value = slug.value.toLowerCase().replace(/\s+/g, '-') }, { capture: true })

// 본문 꾸미기
function put(text: string, start = body.selectionStart, end = body.selectionEnd, pick: [number, number] = [text.length, text.length]): void {
  body.focus()
  body.setRangeText(text, start, end, 'end')
  body.setSelectionRange(start + pick[0], start + pick[1])
  edited()
}
/** 고른 줄마다 앞에 붙인다. 이미 모두 붙어 있으면 뗀다. */
function mark(sign: string): void {
  const start = body.value.lastIndexOf('\n', body.selectionStart - 1) + 1
  const next = body.value.indexOf('\n', body.selectionEnd), end = next < 0 ? body.value.length : next
  const lines = body.value.slice(start, end).split('\n'), all = lines.every((each) => each.startsWith(sign))
  put(lines.map((each) => (all ? each.slice(sign.length) : sign + each)).join('\n'), start, end)
}
const picked = () => body.value.slice(body.selectionStart, body.selectionEnd)
const TOOLS: Record<string, () => void> = {
  bold: () => { const text = picked() || '굵은 글'; put(`**${text}**`, undefined, undefined, [2, 2 + text.length]) },
  heading: () => mark('## '),
  list: () => mark('- '),
  link: () => { const text = picked() || '링크'; put(`[${text}](https://)`, undefined, undefined, [text.length + 3, text.length + 11]) },
}
on('[data-tool]', 'click', (button) => TOOLS[button.dataset.tool!]())

onFile('#inline', async (file) => {
  const words = $('[data-adding]', form)
  words.textContent = '올리고 있어요…'
  try {
    const { url } = await postImage('/ops/blog-image.json', file)
    put(`\n![](${url})\n`, body.selectionEnd)
  } catch (error) { toast((error as Error).message) }
  words.textContent = '그림 넣기'
})
const coverWrong = $('[data-cover-wrong]', form), coverWords = $('.drop em', form)
function setCover(url: string): void {
  cover.value = url
  edited()
}
onFile('#cover', async (file) => {
  coverWrong.hidden = true
  coverWords.textContent = '올리고 있어요…'
  try { setCover((await postImage('/ops/blog-image.json', file)).url) } catch (error) {
    coverWrong.textContent = (error as Error).message
    coverWrong.hidden = false
  }
  coverWords.textContent = '그림 올리기'
})
on('[data-cover-off]', 'click', () => setCover(''))

// 미리 보기
const preview = $('[data-preview]', form)
function write(on: boolean): void {
  $('[data-write]', form).hidden = !on
  $('[data-read]', form).hidden = on
  preview.textContent = on ? '미리 보기' : '계속 쓰기'
  preview.setAttribute('aria-pressed', String(!on))
  if (on) return
  const values = read(), [year, month, day] = (kstDate(from) ?? kstDate(Date.now())!).split('-').map(Number)
  see('category', CATEGORIES[values.category as keyof typeof CATEGORIES])
  see('about', [`${year}년 ${month}월 ${day}일`, `${readingMinutes(values.body_markdown)}분`, values.app_cta !== 'none' && `글 끝에 「${APP_CTAS[values.app_cta as keyof typeof APP_CTAS]}」 버튼`].filter(Boolean).join(' · '))
  const picture = $<HTMLImageElement>('[data-see=cover]', form), nodes = renderMarkdown(values.body_markdown)
  picture.hidden = !values.cover_image_url
  if (values.cover_image_url) picture.src = publicUrl(values.cover_image_url)
  $('[data-see=body]', form).replaceChildren(...(nodes.length ? nodes : ['아직 본문이 없어요']))
}
preview.addEventListener('click', () => write(preview.getAttribute('aria-pressed') === 'true'))

// 나가기 전에 저장한다. 저장할 수 없으면 브라우저가 묻는다. 새 글은 이 브라우저에 남으니 묻지 않는다.
on<HTMLAnchorElement>('.back', 'click', async (link, event) => {
  if (status !== 'draft' || !changed() || missing(read())) return
  event.preventDefault()
  await save('draft')
  if (!changed()) location.assign(link.href)
})
addEventListener('beforeunload', (event) => { if (changed() && (id || !missing(read()))) event.preventDefault() })

/** 쓰다 만 새 글이 있으면 이어서 연다. */
function restore(): void {
  let kept: Partial<Values> | null = null
  try { kept = JSON.parse(localStorage.getItem(KEPT) ?? 'null') } catch {}
  if (id || !kept || !(kept.title || kept.body_markdown || kept.summary || kept.slug)) return
  for (const field of $$<HTMLInputElement>('[name]', form)) {
    const value = kept[field.name as keyof Values] ?? ''
    if (field.type === 'radio') field.checked = field.value === value
    else field.value = value.slice(0, field.name === 'body_markdown' ? LIMITS.body : undefined)
  }
  edited()
  toast('쓰다 만 글을 이어서 열었어요', { label: '새로 쓰기', run: () => { localStorage.removeItem(KEPT); saved = JSON.stringify(read()); location.reload() } })
}
show()
sayWhen()
restore()
