import { renderToString } from 'react-dom/server'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import { App } from './App'

describe('application routes', () => {
  it('renders the connectivity controls on the home route', () => {
    const page = renderToString(
      <MemoryRouter initialEntries={['/']}>
        <App />
      </MemoryRouter>,
    )

    expect(page).toContain('<h1')
    expect(page).toContain('QuerySense AI')
    expect(page).toContain('role="status"')
    expect(page).toContain('Check connection')
  })

  it('links an unmatched route back to the home page', () => {
    const page = renderToString(
      <MemoryRouter initialEntries={['/missing']}>
        <App />
      </MemoryRouter>,
    )

    expect(page).toContain('Page not found')
    expect(page).toContain('href="/"')
  })
})
