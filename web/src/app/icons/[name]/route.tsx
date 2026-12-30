import { APP_ICONS, findIcon } from "../../../lib/appIcons";
import { appIconImage } from "../../../lib/appIconImage";

// The manifest's icons, drawn once at build time; any other name is a 404.
export const dynamicParams = false;

export function generateStaticParams(): { name: string }[] {
  return APP_ICONS.map((icon) => ({ name: icon.file }));
}

export async function GET(_request: Request, { params }: { params: Promise<{ name: string }> }) {
  const icon = findIcon((await params).name);
  if (!icon) return new Response("No such icon", { status: 404 });
  return appIconImage(icon.size, icon.shape);
}
