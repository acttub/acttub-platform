import { blogListClass } from "@acttub/shared/blog-markdown";

import type { KeywordBlock } from "./types";

/** 글 한 절의 본문. 키워드 페이지와 블로그의 내장 글이 함께 쓴다. 상자의 모서리만 자리마다 다르다. */
export function Blocks({ blocks, box }: { blocks: readonly KeywordBlock[]; box: string }) {
  return blocks.map((block, index) => <Block key={index} block={block} box={box} />);
}

function Block({ block, box }: { block: KeywordBlock; box: string }) {
  switch (block.kind) {
    case "p":
      return <p>{block.text}</p>;
    case "h3":
      return <h3 className="pt-3 text-xl font-black text-[#191f28]">{block.text}</h3>;
    case "ul":
    case "ol": {
      const Tag = block.kind;
      return (
        <Tag className={blogListClass[Tag]}>
          {block.items.map((item, index) => <li key={index}>{item}</li>)}
        </Tag>
      );
    }
    case "example":
      return (
        <figure className={`${box} bg-[#f2f4f6] p-6`}>
          <figcaption className="font-black text-[#191f28]">{block.label}</figcaption>
          <div className="mt-3 space-y-2">
            {block.lines.map((line) => (
              <p key={line}>{line}</p>
            ))}
          </div>
        </figure>
      );
  }
}
