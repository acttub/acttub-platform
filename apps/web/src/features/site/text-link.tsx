import Link from "next/link";

/** 글 사이나 칸 아래에 놓는 파란 링크. */
export function TextLink({ className = "", ...props }: React.ComponentProps<typeof Link>) {
  return <Link {...props} className={`font-semibold text-[#3182f6] ${className}`} />;
}
