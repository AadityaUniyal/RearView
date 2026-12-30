import { describe, expect, it } from "vitest";
import { isInstalledApp, isIphone } from "./install";

const ANDROID = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36";
const IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 Version/18.1 Mobile/15E148 Safari/604.1";
const IPAD_AS_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Version/18.1 Safari/605.1.15";

describe("install", () => {
  it("tells iPhones and iPads from everything else", () => {
    expect(isIphone(IPHONE, "iPhone", 5)).toBe(true);
    expect(isIphone(IPAD_AS_MAC, "MacIntel", 5)).toBe(true);
    expect(isIphone(IPAD_AS_MAC, "MacIntel", 0)).toBe(false);
    expect(isIphone(ANDROID, "Linux armv8l", 5)).toBe(false);
  });

  it("knows when the page is open as the installed app", () => {
    expect(isInstalledApp(true, undefined)).toBe(true);
    expect(isInstalledApp(false, true)).toBe(true);
    expect(isInstalledApp(false, undefined)).toBe(false);
  });
});
