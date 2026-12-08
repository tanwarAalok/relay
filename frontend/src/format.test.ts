import { describe, expect, it } from "vitest";
import { between, duration, timeAgo } from "./format";

describe("formatting", () => {
  it("formats durations at a readable precision", () => {
    expect(duration(850)).toBe("850 ms");
    expect(duration(4200)).toBe("4.2 s");
    expect(duration(185_000)).toBe("3 m 05 s");
    expect(duration(7_800_000)).toBe("2 h 10 m");
    expect(duration(null)).toBe("—");
  });

  it("says how long ago", () => {
    const now = Date.parse("2026-12-12T10:00:00Z");
    expect(timeAgo("2026-12-12T09:57:00Z", now)).toBe("3 minutes ago");
    expect(timeAgo("2026-12-12T09:59:58Z", now)).toBe("2 seconds ago");
    expect(timeAgo(null, now)).toBe("—");
  });

  it("measures open-ended spans up to now", () => {
    const now = Date.parse("2026-12-12T10:00:10Z");
    expect(between("2026-12-12T10:00:00Z", null, now)).toBe(10_000);
    expect(between(null, null, now)).toBeNull();
  });
});
