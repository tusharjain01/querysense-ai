import axios, { CanceledError, type InternalAxiosRequestConfig } from 'axios'
import { useAuthStore, type AccessSession, type UserProfile } from './authStore'

type Credentials = { email: string; password: string }
type RetryConfig = InternalAxiosRequestConfig & {
  authRetried?: boolean
  authEpoch?: number
}

const cookies = axios.create({
  baseURL: '/api/v1/auth',
  withCredentials: true,
  withXSRFToken: false,
  allowAbsoluteUrls: false,
  timeout: 10_000,
})

export const api = axios.create({
  baseURL: '/api/v1',
  allowAbsoluteUrls: false,
  timeout: 10_000,
})

let refreshFlight: Promise<AccessSession | null> | null = null
let logoutFlight: Promise<void> | null = null
let authEpoch = 0

async function cookiePost<T>(path: string, body?: Credentials) {
  const { data } = await cookies.get<{ token: string }>('/csrf')
  return cookies.post<T>(path, body, {
    headers: { 'X-XSRF-TOKEN': data.token },
  })
}

export async function registerAccount(credentials: Credentials) {
  return (await cookiePost<UserProfile>('/register', credentials)).data
}

export async function login(credentials: Credentials) {
  const { data } = await cookiePost<AccessSession>('/login', credentials)
  authEpoch++
  useAuthStore.getState().setSession(data)
}

export function refreshSession(): Promise<AccessSession | null> {
  if (logoutFlight) return Promise.resolve(null)
  if (!refreshFlight) {
    refreshFlight = cookiePost<AccessSession>('/refresh')
      .then(({ data }) => {
        useAuthStore.getState().setSession(data)
        return data
      })
      .catch((error: unknown) => {
        authEpoch++
        const expired =
          axios.isAxiosError(error) && error.response?.status === 401
        useAuthStore
          .getState()
          .setSession(
            null,
            expired
              ? undefined
              : 'Could not restore your session. Please sign in again.',
          )
        return null
      })
      .finally(() => {
        refreshFlight = null
      })
  }
  return refreshFlight
}

export function logout(): Promise<void> {
  if (!logoutFlight) {
    logoutFlight = Promise.resolve(refreshFlight)
      .then(() => cookiePost<void>('/logout'))
      .then(() => {
        authEpoch++
        useAuthStore.getState().setSession(null)
      })
      .finally(() => {
        logoutFlight = null
      })
  }
  return logoutFlight
}

api.interceptors.request.use((config: RetryConfig) => {
  config.authEpoch ??= authEpoch
  if (logoutFlight || config.authEpoch !== authEpoch) {
    throw new CanceledError('The authentication session changed.')
  }
  const token = useAuthStore.getState().session?.accessToken
  if (token) config.headers.set('Authorization', 'Bearer ' + token)
  else config.headers.delete('Authorization')
  return config
})

api.interceptors.response.use(undefined, async (error: unknown) => {
  if (!axios.isAxiosError(error) || error.response?.status !== 401) throw error
  const request: RetryConfig | undefined = error.config
  const current = useAuthStore.getState().session
  if (
    !request ||
    request.authRetried ||
    request.authEpoch !== authEpoch ||
    !current ||
    logoutFlight
  )
    throw error

  request.authRetried = true
  const session =
    request.headers.get('Authorization') === 'Bearer ' + current.accessToken
      ? await refreshSession()
      : current
  if (!session || request.authEpoch !== authEpoch || logoutFlight) throw error
  return api.request(request)
})

export function authErrorMessage(error: unknown): string {
  if (!axios.isAxiosError<{ code?: string }>(error))
    return 'Something went wrong. Please try again.'
  switch (error.response?.data?.code) {
    case 'ACCOUNT_EXISTS':
      return 'An account already exists for that email. Try signing in.'
    case 'INVALID_CREDENTIALS':
      return 'The email or password is incorrect.'
    case 'INVALID_REQUEST':
      return 'Check your email and password and try again.'
    case 'RATE_LIMIT_EXCEEDED': {
      const seconds = Number(error.response?.headers['retry-after'])
      return Number.isSafeInteger(seconds) && seconds > 0
        ? `Too many sign-in attempts. Try again in ${seconds} seconds.`
        : 'Too many sign-in attempts. Wait and try again.'
    }
    case 'CSRF_INVALID':
      return 'This request could not be verified. Please try again.'
    default:
      return 'The authentication service could not complete the request. Please try again.'
  }
}
