import { FOCUS } from "@/features/site/ui";

type Props = { q: string; a: string; className?: string; children?: React.ReactNode };

/** 누르면 답이 펼쳐지는 질문 하나. `children` 은 답 아래에 붙는 링크다. */
export function FaqItem({ q, a, className = "sm:text-lg", children }: Props) {
  return (
    <details className="group border-b border-[#e5e8eb]">
      <summary
        className={`flex cursor-pointer list-none items-center justify-between gap-4 py-5 text-base font-bold ${className} ${FOCUS}`}
      >
        {q}
        <span
          aria-hidden="true"
          className="text-[22px] font-normal text-[#8b95a1] transition group-open:rotate-45"
        >
          +
        </span>
      </summary>
      <div className="pb-5">
        <p className="text-[15.5px] leading-[1.65] text-[#4e5968]">{a}</p>
        {children}
      </div>
    </details>
  );
}
