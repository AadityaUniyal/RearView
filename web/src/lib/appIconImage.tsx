import { ImageResponse } from "next/og";
import { ICON_COLOURS, MARK_ASPECT, markWidth, type IconShape } from "./appIcons";

/**
 * Draws the app's mark as a PNG: a route line through three stops on the header's ink, the middle stop the
 * brand's orange dot. Used by the manifest's icons, the browser tab's icon and the iPhone home-screen icon.
 */
export function appIconImage(size: number, shape: IconShape): ImageResponse {
  const width = markWidth(size, shape);
  const height = Math.round(width * MARK_ASPECT);
  const side = Math.round(width * 0.2);
  const ring = Math.max(1, Math.round(width * 0.055));
  const line = Math.max(1, Math.round(width * 0.07));

  return new ImageResponse(
    (
      <div
        style={{
          width: "100%",
          height: "100%",
          display: "flex",
          alignItems: "center",
          justifyContent: "center",
          background: ICON_COLOURS.ground,
          borderRadius: shape === "rounded" ? Math.round(size * 0.22) : 0,
        }}
      >
        <div
          style={{
            position: "relative",
            width,
            height,
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
          }}
        >
          <div
            style={{
              position: "absolute",
              left: side / 2,
              right: side / 2,
              top: (height - line) / 2,
              height: line,
              background: ICON_COLOURS.line,
            }}
          />
          <Stop diameter={side} ring={ring} />
          <div
            style={{ width: height, height, borderRadius: "50%", background: ICON_COLOURS.stop }}
          />
          <Stop diameter={side} ring={ring} />
        </div>
      </div>
    ),
    { width: size, height: size },
  );
}

function Stop({ diameter, ring }: { diameter: number; ring: number }) {
  return (
    <div
      style={{
        width: diameter,
        height: diameter,
        borderRadius: "50%",
        border: `${ring}px solid ${ICON_COLOURS.line}`,
        background: ICON_COLOURS.ground,
      }}
    />
  );
}
