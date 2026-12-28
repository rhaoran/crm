/** A browser profile may be used by several enterprises. Never reuse their business drafts. */
const SCOPE_KEY = 'wk_ai_crm:session_scope:v1'
export function setTenantStorageScope(tenantId: string, userId: string): void {
  localStorage.setItem(SCOPE_KEY, `${tenantId}:${userId}`)
}
export function tenantStorageKey(key: string): string {
  return `${key}:${localStorage.getItem(SCOPE_KEY) || 'anonymous'}`
}
