import assert from "node:assert/strict";
import test from "node:test";

import { kstDayKey } from "../src/kst.ts";

test("기기 시간대와 무관하게 한국 날짜를 낸다", () => {
  const was = process.env.TZ;
  try {
    for (const zone of ["Asia/Seoul", "America/New_York"]) {
      process.env.TZ = zone;
      // UTC 10월 7일 15:30 = KST 10월 8일 00:30
      assert.equal(kstDayKey(new Date("2026-10-07T15:30:00Z")), "2026-10-08");
      // UTC 10월 7일 14:59 = KST 10월 7일 23:59
      assert.equal(kstDayKey("2026-10-07T14:59:00Z"), "2026-10-07");
      assert.equal(kstDayKey(), kstDayKey(Date.now()));
    }
  } finally {
    if (was === undefined) delete process.env.TZ;
    else process.env.TZ = was;
  }
});
