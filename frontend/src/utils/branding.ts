export const BRAND_NAME = '汐木科技'
export const BRAND_LOGO_URL = `${import.meta.env.BASE_URL}logo.png`

/** Normalize legacy brand names in text intended for display. */
export function formatBrandText(text: string): string {
  return text.replace(/悟空|wu[\s_-]*kong/gi, BRAND_NAME)
}
