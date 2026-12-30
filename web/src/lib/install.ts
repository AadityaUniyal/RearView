/**
 * Whether this is an iPhone or iPad, where no browser offers an install button and the app is added from the
 * Share menu instead. iPads ask for desktop pages and call themselves a Mac, so a Mac with a touch screen counts.
 */
export function isIphone(userAgent: string, platform: string, maxTouchPoints: number): boolean {
  return /iPhone|iPad|iPod/.test(userAgent) || (platform === "MacIntel" && maxTouchPoints > 1);
}

/** Whether the page is open as the installed app rather than in a browser tab. */
export function isInstalledApp(displayModeStandalone: boolean, iosStandalone: boolean | undefined): boolean {
  return displayModeStandalone || iosStandalone === true;
}
