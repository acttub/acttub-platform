import { parseMarkdown, type MarkdownBlock, type MarkdownSpan } from "@acttub/shared/markdown";

/**
 * 동의 문서 본문을 그린다(해석은 packages/shared 의 markdown).
 *
 * 서버가 내려주는 마크다운 원문을 렌더하되 raw HTML 은 다루지 않는다 — 파서가 텍스트 스팬만
 * 내놓으므로 dangerouslySetInnerHTML 이 필요 없고, 그래서 XSS 표면이 생기지 않는다.
 */
export function ConsentMarkdown({ source }: { source: string }) {
  return <Blocks blocks={parseMarkdown(source)} />;
}

// 글만 든 블록의 태그와 모양. 카드 안에 이미 h2(문서 제목)가 있어서 본문 제목은 h3 부터 시작한다.
const TEXT = {
  heading1: ["h3", "text-base font-bold tracking-[-0.02em] text-[#191f28]"],
  heading2: ["h4", "text-sm font-bold text-[#191f28]"],
  heading3: ["h5", "text-[13px] font-semibold text-[#333d4b]"],
  paragraph: ["p", "text-sm leading-6 text-[#4e5968]"],
  quote: ["blockquote", "border-l-2 border-[#d1d6db] pl-3 text-sm leading-6 text-[#8b95a1]"],
} as const;

function Blocks({ blocks }: { blocks: MarkdownBlock[] }) {
  return blocks.map((block, index) => {
    // 첫 블록은 위 여백 없이 붙이고, 제목 앞은 문단보다 넉넉하게 띄운다.
    const gap = index === 0 ? "" : block.type === "heading" ? "mt-5" : "mt-3";
    switch (block.type) {
      case "rule":
        return <hr key={index} className={`${gap} border-t border-[#e5e8eb]`} />;
      case "list": {
        const [List, marker] = block.ordered ? (["ol", "list-decimal"] as const) : (["ul", "list-disc"] as const);
        return (
          <List key={index} className={`${gap} space-y-1 pl-5 text-sm leading-6 text-[#4e5968] ${marker}`}>
            {block.items.map((item, itemIndex) => (
              <li key={itemIndex} value={item.number ?? undefined} className="pl-1 marker:text-[#8b95a1]">
                <Spans spans={item.spans} />
                <Blocks blocks={item.children} />
              </li>
            ))}
          </List>
        );
      }
      case "table":
        // 처리방침의 수탁자 표처럼 열이 넓은 표가 본문 스크롤 박스를 밀지 않도록 표만 따로 가로 스크롤을 갖는다.
        return (
          <div key={index} className={`${gap} overflow-x-auto rounded-xl border border-[#e5e8eb]`}>
            <table className="w-full border-collapse text-[13px] leading-5">
              <thead>
                <tr>
                  {block.header.map((cell, cellIndex) => (
                    <th
                      key={cellIndex}
                      className="border-b border-[#e5e8eb] bg-[#f2f4f6] px-3 py-2 text-left font-semibold text-[#333d4b]"
                    >
                      <Spans spans={cell} />
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {block.rows.map((row, rowIndex) => (
                  <tr key={rowIndex} className="border-b border-[#f2f4f6] last:border-b-0">
                    {row.map((cell, cellIndex) => (
                      <td key={cellIndex} className="px-3 py-2 align-top text-[#4e5968]">
                        <Spans spans={cell} />
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        );
      default: {
        const [Tag, style] = TEXT[block.type === "heading" ? (`heading${block.depth}` as const) : block.type];
        return (
          <Tag key={index} className={`${gap} ${style}`}>
            <Spans spans={block.spans} />
          </Tag>
        );
      }
    }
  });
}

function Spans({ spans }: { spans: MarkdownSpan[] }) {
  return spans.map(({ text, href, bold, italic, code }, index) => {
    if (href) {
      return (
        <a
          key={index}
          href={href}
          target="_blank"
          rel="noopener noreferrer"
          className="text-[#3182f6] underline underline-offset-2"
        >
          {text}
        </a>
      );
    }
    if (bold) return <strong key={index} className="font-semibold text-[#333d4b]">{text}</strong>;
    if (italic) return <em key={index}>{text}</em>;
    if (code) return <code key={index} className="rounded bg-[#f2f4f6] px-1 py-0.5 text-[13px]">{text}</code>;
    return <span key={index}>{text}</span>;
  });
}
