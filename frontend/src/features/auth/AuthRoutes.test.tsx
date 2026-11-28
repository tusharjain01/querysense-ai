// @vitest-environment jsdom
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from '@/app/App'
import { useAuthStore } from './authStore'

const client = vi.hoisted(() => ({
  login: vi.fn(),
  registerAccount: vi.fn(),
  refreshSession: vi.fn(),
  logout: vi.fn(),
  authErrorMessage: vi.fn(),
  api: { get: vi.fn() },
}))
vi.mock('./authClient', () => client)

const user = { id: 'profile-id', email: 'person@example.invalid' }
const session = { user, accessToken: 'test-token', expiresIn: 300 }

function page(route: string) {
  render(
    <MemoryRouter initialEntries={[route]}>
      <App />
    </MemoryRouter>,
  )
}

beforeEach(() => {
  vi.resetAllMocks()
  useAuthStore.getState().setSession(null)
})
afterEach(cleanup)

describe('authentication forms and routes', () => {
  it('validates login fields and shows a safe server error', async () => {
    const interactions = userEvent.setup()
    page('/login')

    await interactions.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByText('Enter a valid email address.')).toBeTruthy()
    expect(screen.getByText('Enter your password.')).toBeTruthy()
    expect(client.login).not.toHaveBeenCalled()

    client.login.mockRejectedValueOnce(new Error('internal details'))
    client.authErrorMessage.mockReturnValue(
      'The email or password is incorrect.',
    )
    await interactions.type(screen.getByLabelText('Email'), user.email)
    await interactions.type(
      screen.getByLabelText('Password'),
      'Example-password',
    )
    await interactions.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('alert')).toHaveProperty(
      'textContent',
      'The email or password is incorrect.',
    )
    expect(client.login).toHaveBeenCalledWith({
      email: user.email,
      password: 'Example-password',
    })
  })

  it('validates registration length and returns to sign-in on success', async () => {
    const interactions = userEvent.setup()
    client.registerAccount.mockResolvedValueOnce(user)
    page('/register')
    await interactions.type(screen.getByLabelText('Email'), user.email)
    await interactions.type(screen.getByLabelText('Password'), 'short')
    await interactions.click(
      screen.getByRole('button', { name: 'Create account' }),
    )
    expect(await screen.findByText('Use at least 12 characters.')).toBeTruthy()
    expect(client.registerAccount).not.toHaveBeenCalled()

    await interactions.clear(screen.getByLabelText('Password'))
    await interactions.type(
      screen.getByLabelText('Password'),
      'Example-password',
    )
    await interactions.click(
      screen.getByRole('button', { name: 'Create account' }),
    )
    expect(
      await screen.findByText('Account created. Sign in to continue.'),
    ).toBeTruthy()
  })

  it('waits for session restoration before redirecting a guest', async () => {
    useAuthStore.setState({ status: 'checking' })
    let finishRestore!: () => void
    client.refreshSession.mockImplementationOnce(() =>
      new Promise<void>((resolve) => {
        finishRestore = resolve
      }).then(() => useAuthStore.getState().setSession(null)),
    )
    page('/account')
    expect(screen.getByRole('status').textContent).toMatch(
      /Checking your session/,
    )
    expect(screen.queryByText('Your account')).toBeNull()

    finishRestore()
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeTruthy()
    expect(client.refreshSession).toHaveBeenCalledTimes(1)
  })

  it('loads the protected profile and redirects after logout', async () => {
    useAuthStore.getState().setSession(session)
    client.api.get.mockResolvedValueOnce({ data: user })
    client.logout.mockImplementationOnce(async () =>
      useAuthStore.getState().setSession(null),
    )
    page('/account')
    expect(await screen.findByText(user.email)).toBeTruthy()
    await userEvent
      .setup()
      .click(screen.getByRole('button', { name: 'Sign out' }))
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeTruthy()
    expect(client.logout).toHaveBeenCalledTimes(1)
  })
})
