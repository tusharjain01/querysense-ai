// @vitest-environment jsdom
import { cleanup, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useAuthStore } from '@/features/auth/authStore'
import { App } from './App'

function renderRoute(path: string) {
  render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
}

describe('application routes', () => {
  beforeEach(() => useAuthStore.setState({ status: 'guest', session: null }))
  afterEach(() => {
    cleanup()
    useAuthStore.setState(useAuthStore.getInitialState())
  })

  it('introduces QuerySense before offering registration on the home route', () => {
    renderRoute('/')
    const headline = screen.getByRole('heading', {
      level: 1,
      name: 'Ask questions about your data in plain English',
    })
    const registration = screen.getByRole('region', {
      name: 'Create an account',
    })
    expect(
      headline.compareDocumentPosition(registration) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(
      within(registration)
        .getByRole('link', { name: 'Sign in' })
        .getAttribute('href'),
    ).toBe('/login')
    expect(
      screen.queryByRole('button', { name: 'Check connection' }),
    ).toBeNull()
  })

  it('keeps the connection check on the status route', () => {
    renderRoute('/status')
    expect(
      screen.getByRole('button', { name: 'Check connection' }),
    ).toBeTruthy()
  })

  it('links an unmatched route back to the home page', () => {
    renderRoute('/missing')
    expect(screen.getByRole('heading', { name: 'Page not found' })).toBeTruthy()
    expect(
      screen
        .getByRole('link', { name: 'Return to QuerySense AI' })
        .getAttribute('href'),
    ).toBe('/')
  })
})
