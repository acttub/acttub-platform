// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { renderMarkdown } from './blog-preview'

function preview(source: string) {
  const box = document.createElement('article')
  box.replaceChildren(...renderMarkdown(source))
  return box
}

describe('블로그 미리보기', () => {
  it('공개 글과 같은 소제목 단계와 줄바꿈을 쓴다', () => {
    const box = preview('## 제목\n[더 보기](/app)\n다음 줄\n\n#### 작은 제목')
    expect(box.querySelector('h2')?.textContent).toBe('제목')
    expect(box.querySelector('h3')?.textContent).toBe('작은 제목')
    expect(box.querySelector('p')?.textContent).toBe('더 보기 다음 줄')
    expect(box.querySelector('br')).toBeNull()
  })

  it.each([
    ['/app', 'https://acttub.com/app'],
    ['/blog/a?q=1#top', 'https://acttub.com/blog/a?q=1#top'],
    ['#top', '#top'],
    ['mailto:writer@example.test', 'mailto:writer@example.test'],
    ['https://a.example/', 'https://a.example/'],
  ])('편집 탭을 떠나지 않게 %s 링크를 새 탭으로 연다', (href, expected) => {
    const link = preview(`[보기](${href})`).querySelector('a')!
    expect(link.getAttribute('href')).toBe(expected)
    expect(link.target).toBe('_blank')
    expect(link.rel).toBe('noopener noreferrer nofollow')
  })

  it('목록·인용·코드·구분선과 그림을 보여 준다', () => {
    const box = preview('- a\n* b\n1. c\n> 인용\n> 다음 줄\n---\n```\n<code>\n```\n![](/v2/blog/images/x.png)')
    expect([...box.querySelectorAll('ul li')].map((li) => li.textContent)).toEqual(['a', 'b'])
    expect(box.querySelector('ol li')?.textContent).toBe('c')
    expect(box.querySelector('blockquote')?.textContent).toBe('인용 다음 줄')
    expect(box.querySelector('pre code')?.textContent).toBe('<code>')
    expect(box.querySelector('hr')).not.toBeNull()
    const image = box.querySelector('img')!
    expect(image.getAttribute('src')).toBe('https://acttub.com/v2/blog/images/x.png')
    expect(image.alt).toBe('')
    expect(image.getAttribute('loading')).toBe('lazy')
  })

  it('원문 HTML·위험한 주소는 글자로만 남긴다', () => {
    const source = '<script>alert(1)</script> <img src=x onerror=alert(2)> [x](javascript:alert(1)) ![](data:image/svg+xml,x) [y](//example.test)'
    const box = preview(source)
    expect(box.textContent).toBe(source)
    expect(box.querySelector('script, img, a, [onerror]')).toBeNull()
  })

  it('겹친 링크와 이미지, 따옴표가 속성을 더 만들지 못한다', () => {
    for (const markdown of [
      '![가 [나](https://a.example/)](https://b.example/x=1/)',
      '[![가](https://a.example/x.png)](https://b.example/x=1/)',
      '[가 ![나](https://a.example/)](https://b.example/x=1/)',
      '![x" onerror="alert(1)](/image)',
      '[링크](https://a.example/"onclick="x)',
    ]) {
      const box = preview(markdown)
      const names = [...box.querySelectorAll('*')].flatMap((element) => element.getAttributeNames())
      expect(names.filter((name) => !['src', 'alt', 'loading', 'href', 'target', 'rel', 'class'].includes(name)), markdown).toEqual([])
      expect(box.querySelectorAll('img, a'), markdown).toHaveLength(1)
    }
  })

  it('주소에 든 별표는 그대로 두고 외부 링크 안팎의 글자만 강조한다', () => {
    expect(preview('[가](https://a.example/*b*)').querySelector('a')?.getAttribute('href')).toBe('https://a.example/*b*')
    const box = preview('**[가](https://a.example/)** [**나**](https://a.example/)')
    const link = box.querySelector<HTMLAnchorElement>('strong > a')!
    expect(link.textContent).toBe('가')
    expect(link.target).toBe('_blank')
    expect(link.rel).toBe('noopener noreferrer nofollow')
    expect(box.querySelector('a > strong')?.textContent).toBe('나')
  })
})
