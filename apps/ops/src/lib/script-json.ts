/** `<script type="application/json" set:html>` 에 넣을 JSON. 값에 `</script>` 가 들어 있어도 태그가 닫히지 않게 `<` 를 바꾼다. */
export const scriptJson = (value: unknown): string => JSON.stringify(value).replace(/</g, '\\u003c')
