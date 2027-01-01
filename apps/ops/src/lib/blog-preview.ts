import { type BlogNode, parseBlogMarkdown } from '@acttub/shared/blog-markdown'
import { publicUrl } from './blog'

function render(node: BlogNode): HTMLElement | string {
  if (typeof node === 'string') return node
  const element = document.createElement(node.tag)
  for (const [name, value] of Object.entries(node.attrs)) {
    element.setAttribute(name === 'className' ? 'class' : name, value)
  }
  if (element instanceof HTMLAnchorElement) {
    // 미리보기에서 링크를 확인해도 저장 전인 편집 탭을 떠나지 않는다.
    element.target = '_blank'
    element.rel = 'noopener noreferrer nofollow'
    if (node.attrs.href?.startsWith('/')) element.href = publicUrl(node.attrs.href)
  }
  if (element instanceof HTMLImageElement) element.src = publicUrl(node.attrs.src ?? '')
  element.append(...node.children.map(render))
  return element
}

export function renderMarkdown(source: string) {
  return parseBlogMarkdown(source).map(render)
}
