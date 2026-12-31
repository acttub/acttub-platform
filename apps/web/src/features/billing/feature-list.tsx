/** 요금 칸 안의 기능 목록. 홈과 요금 화면이 함께 쓴다. */
export function FeatureList({ items }: { items: string[] }) {
  return (
    <ul className="mt-5 divide-y divide-[#edf0f3] border-t border-[#edf0f3] text-[15.5px] text-[#333d4b]">
      {items.map((item) => (
        <li key={item} className="py-2.5">
          {item}
        </li>
      ))}
    </ul>
  );
}
