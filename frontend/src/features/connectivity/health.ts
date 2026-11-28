export async function checkBackend(timeoutMs = 3000): Promise<boolean> {
  let timeoutId: ReturnType<typeof setTimeout> | undefined
  try {
    const controller = new AbortController()
    timeoutId = setTimeout(() => controller.abort(), timeoutMs)
    const response = await fetch('/actuator/health', {
      headers: { Accept: 'application/json' },
      cache: 'no-store',
      signal: controller.signal,
    })
    if (!response.ok) return false

    const payload: unknown = await response.json()
    return (
      typeof payload === 'object' &&
      payload !== null &&
      'status' in payload &&
      payload.status === 'UP'
    )
  } catch {
    return false
  } finally {
    clearTimeout(timeoutId)
  }
}
