/** A rejected request from an old session must never log out a newer login. */
export function shouldExpireSession(requestAuthorization: unknown, currentToken: string | null, url?: string): boolean {
  if (url?.split('?')[0].endsWith('/auth/login')) return false
  if (typeof requestAuthorization !== 'string' || !requestAuthorization.startsWith('Bearer ')) return !currentToken
  return requestAuthorization.slice(7) === currentToken
}
