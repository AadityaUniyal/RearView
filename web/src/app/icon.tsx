import { appIconImage } from "../lib/appIconImage";

// The browser tab's icon: the app's mark, small.
export const size = { width: 48, height: 48 };
export const contentType = "image/png";

export default function Icon() {
  return appIconImage(size.width, "rounded");
}
