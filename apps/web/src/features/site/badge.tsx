// 여러 공개 화면이 함께 쓰는 배지와 고르는 단추.

const BADGE_TONE = {
  gray: "bg-[#f2f4f6] text-[#4e5968]",
  faint: "bg-[#f2f4f6] text-[#8b95a1]",
  off: "bg-[#e5e8eb] text-[#8b95a1]",
  blue: "bg-[#e8f3ff] text-[#3182f6]",
  orange: "bg-[#fff4e6] text-[#b45309]",
  red: "bg-[#fff0f0] text-[#e5484d]",
  strong: "bg-[#3182f6] text-white",
  dark: "bg-[#191f28] text-white",
};
const BADGE_SIZE = {
  xs: "px-2 py-0.5 text-[10px]",
  sm: "px-2 py-0.5 text-[11px]",
  md: "px-2.5 py-1 text-[11px]",
  lg: "px-2.5 py-1 text-[12px]",
};
export type BadgeTone = keyof typeof BADGE_TONE;

/** 이름 옆에 붙는 둥근 배지. */
export function Badge({
  tone = "gray",
  size = "sm",
  className = "",
  children,
}: {
  tone?: BadgeTone;
  size?: keyof typeof BADGE_SIZE;
  className?: string;
  children: React.ReactNode;
}) {
  return (
    <span
      className={`rounded-full font-black ${BADGE_SIZE[size]} ${BADGE_TONE[tone]} ${className}`}
    >
      {children}
    </span>
  );
}

/** 목록을 좁히는 둥근 단추. 켜고 끈 색을 따로 주지 않으면 파랑과 회색이다. */
export function Chip({
  on,
  colors = ["bg-[#3182f6] text-white", "bg-[#f2f4f6] text-[#4e5968]"],
  ...props
}: { on: boolean; colors?: [on: string, off: string] } & React.ComponentProps<"button">) {
  return (
    <button
      type="button"
      aria-pressed={on}
      className={`rounded-full px-3 py-1.5 text-[12px] font-black ${colors[on ? 0 : 1]}`}
      {...props}
    />
  );
}
