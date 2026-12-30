/**
 * 구조화 데이터를 값마다 `<script type="application/ld+json">` 하나로 싣는다. 글 제목처럼 서버에서 온 글자가 HTML 로
 * 읽히지 않게 `<` 를 JSON 의 이스케이프로 바꾼다. JSON 으로 읽은 값은 그대로다.
 */
export function JsonLd({ values }: { values: readonly { "@id": string }[] }) {
  return values.map((value) => (
    <script
      key={value["@id"]}
      type="application/ld+json"
      dangerouslySetInnerHTML={{ __html: JSON.stringify(value).replace(/</g, "\\u003c") }}
    />
  ));
}
