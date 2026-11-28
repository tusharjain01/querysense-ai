import {
  AxiosError,
  type AxiosResponse,
  type InternalAxiosRequestConfig,
} from 'axios'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { api, login } from './authClient'
import { useAuthStore } from './authStore'

const adapter = vi.hoisted(() => vi.fn())
vi.mock('axios', async (importOriginal) => {
  const actual = await importOriginal<typeof import('axios')>()
  return {
    ...actual,
    default: {
      create: (config: Parameters<typeof actual.default.create>[0]) =>
        actual.default.create({ ...config, adapter }),
      isAxiosError: actual.default.isAxiosError,
    },
  }
})

const user = { id: 'id', email: 'test@example.invalid' }
const previous = { accessToken: 'expired', expiresIn: 300, user }
const renewed = { ...previous, accessToken: 'renewed' }

function reply(
  config: InternalAxiosRequestConfig,
  status: number,
  data: unknown,
): AxiosResponse {
  return { config, data, headers: {}, status, statusText: '' }
}

beforeEach(() => {
  adapter.mockReset()
  useAuthStore.getState().setSession(previous)
})

describe('authenticated Axios requests', () => {
  it('cancels a queued retry if a different session signs in before dispatch', async () => {
    const replacement = { ...renewed, user: { ...user, id: 'different-user' } }
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === '/csrf') return reply(config, 200, { token: 'csrf' })
      if (config.url === '/refresh') return reply(config, 200, renewed)
      if (config.url === '/login') return reply(config, 200, replacement)
      throw new AxiosError(
        'Unauthorized',
        undefined,
        config,
        undefined,
        reply(config, 401, {}),
      )
    })
    const interceptor = api.interceptors.request.use(async (config) => {
      if (
        (config as InternalAxiosRequestConfig & { authRetried?: boolean })
          .authRetried
      ) {
        await login({ email: user.email, password: 'synthetic-password' })
      }
      return config
    })
    try {
      await expect(api.get('/auth/me')).rejects.toHaveProperty(
        'code',
        'ERR_CANCELED',
      )
      expect(useAuthStore.getState().session).toEqual(replacement)
      expect(
        adapter.mock.calls.filter(([config]) => config.url === '/auth/me'),
      ).toHaveLength(1)
    } finally {
      api.interceptors.request.eject(interceptor)
    }
  })

  it('uses one refresh for simultaneous 401 responses and retries with the renewed token', async () => {
    let refreshCount = 0
    let protectedRequests = 0
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === '/csrf') return reply(config, 200, { token: 'csrf' })
      if (config.url === '/refresh') {
        refreshCount++
        expect(config.headers.get('X-XSRF-TOKEN')).toBe('csrf')
        return reply(config, 200, renewed)
      }
      protectedRequests++
      if (config.headers.get('Authorization') === 'Bearer expired') {
        throw new AxiosError(
          'Unauthorized',
          undefined,
          config,
          undefined,
          reply(config, 401, {}),
        )
      }
      expect(config.headers.get('Authorization')).toBe('Bearer renewed')
      return reply(config, 200, user)
    })

    const results = await Promise.all([
      api.get('/auth/me'),
      api.get('/auth/me'),
    ])
    expect(results.map((result) => result.data)).toEqual([user, user])
    expect(refreshCount).toBe(1)
    expect(protectedRequests).toBe(4)
    expect(useAuthStore.getState().session).toEqual(renewed)
  })

  it('clears the session when the refresh cookie expires without looping', async () => {
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === '/csrf') return reply(config, 200, { token: 'csrf' })
      throw new AxiosError(
        'Unauthorized',
        undefined,
        config,
        undefined,
        reply(config, 401, {}),
      )
    })

    await expect(api.get('/auth/me')).rejects.toBeInstanceOf(AxiosError)
    expect(useAuthStore.getState().session).toBeNull()
    expect(adapter.mock.calls.map(([request]) => request.url)).toEqual([
      '/auth/me',
      '/csrf',
      '/refresh',
    ])
  })
})
