import { describe, expect, it } from "vitest";
import { APP_ICONS, MARK_ASPECT, SAFE_ZONE, findIcon, iconPath, markWidth } from "./appIcons";

describe("app icons", () => {
  it("has the 192 and 512 pixel icons Chrome for Android needs, and a maskable one", () => {
    const any = APP_ICONS.filter((icon) => icon.purpose === "any").map((icon) => icon.size);
    expect(any).toEqual(expect.arrayContaining([192, 512]));
    expect(APP_ICONS.some((icon) => icon.purpose === "maskable" && icon.size >= 512)).toBe(true);
  });

  it("keeps the whole mark of a maskable icon inside the safe zone", () => {
    for (const icon of APP_ICONS.filter((i) => i.shape === "maskable")) {
      const halfWidth = markWidth(icon.size, icon.shape) / 2;
      const halfHeight = (markWidth(icon.size, icon.shape) * MARK_ASPECT) / 2;
      // The mark's farthest corner from the centre must lie within the safe circle.
      expect(Math.hypot(halfWidth, halfHeight)).toBeLessThanOrEqual((icon.size * SAFE_ZONE) / 2);
    }
  });

  it("serves each icon under /icons by its file name, and knows no other", () => {
    for (const icon of APP_ICONS) {
      expect(iconPath(icon)).toBe(`/icons/${icon.file}`);
      expect(findIcon(icon.file)).toBe(icon);
    }
    expect(findIcon("../manifest.ts")).toBeUndefined();
  });
});
