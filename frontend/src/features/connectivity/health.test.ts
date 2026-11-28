import { afterEach, describe, expect, it, vi } from 'vitest'
import { checkBackend } from './health'

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('backend health check', () => {
  it('requests the relative health endpoint and accepts UP', async () => {
    const fetchMock = vi.fn().mockResolvedValue(Response.json({ status: 'UP' }))
    vi.stubGlobal('fetch', fetchMock)

    await expect(checkBackend()).resolves.toBe(true)
    expect(fetchMock).toHaveBeenCalledWith(
      '/actuator/health',
      expect.objectContaining({
        cache: 'no-store',
        signal: expect.any(AbortSignal),
      }),
    )
  })

  it.each([
    () => Response.json({ status: 'DOWN' }, { status: 503 }),
    () => Response.json({ status: 'DOWN' }),
    () => Response.json(null),
    () => new Response('<html>'),
  ])(
    'treats unhealthy or unexpected responses as unavailable',
    async (response) => {
      vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response()))
      await expect(checkBackend()).resolves.toBe(false)
    },
  )

  it('handles a failed request', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockRejectedValue(new TypeError('Network error')),
    )
    await expect(checkBackend()).resolves.toBe(false)
  })

  it('aborts a pending request at the deadline', async () => {
    vi.useFakeTimers()
    vi.stubGlobal(
      'fetch',
      vi.fn(
        (_url: string, { signal }: { signal: AbortSignal }) =>
          new Promise<Response>((_resolve, reject) => {
            signal.addEventListener('abort', () => reject(signal.reason), {
              once: true,
            })
          }),
      ),
    )

    const result = checkBackend(100)
    await vi.advanceTimersByTimeAsync(100)

    await expect(result).resolves.toBe(false)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('clears the timeout when the request completes', async () => {
    vi.useFakeTimers()
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(Response.json({ status: 'UP' })),
    )

    await expect(checkBackend()).resolves.toBe(true)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('reports unavailable when request setup fails', async () => {
    vi.stubGlobal('AbortController', undefined)

    await expect(checkBackend()).resolves.toBe(false)
  })
})
