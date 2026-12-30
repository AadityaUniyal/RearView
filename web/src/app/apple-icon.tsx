import { appIconImage } from "../lib/appIconImage";

// The iPhone home-screen icon. It fills the square: iOS rounds the corners itself, and draws clear corners black.
export const size = { width: 180, height: 180 };
export const contentType = "image/png";

export default function AppleIcon() {
  return appIconImage(size.width, "full");
}
