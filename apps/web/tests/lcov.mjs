import { Readable } from "node:stream";
import { lcov } from "node:test/reporters";

// tsx가 파일 앞에 넣는 JSX 런타임 import에는 원본 줄이 없다. Node 24가 이때
// BRDA:undefined로 내보내는 모듈 진입 분기만 파일 시작 줄에 둔다.
export default async function* report(source) {
  for await (const event of source) {
    if (event.type !== "test:coverage") continue;
    for (const file of event.data.summary.files) {
      const entry = file.branches[0];
      if (entry && entry.line === undefined) entry.line = 1;
    }
    yield* Readable.from([event]).pipe(lcov());
  }
}
