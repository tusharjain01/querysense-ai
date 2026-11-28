import { useState } from 'react'
import { Link } from 'react-router'
import { Button } from '@/components/ui/button'
import { checkBackend } from './health'

const messages = {
  idle: 'Check whether the backend is running.',
  checking: 'Checking backend…',
  connected: 'Backend is reachable.',
  unavailable: 'Backend unavailable. Start the API on port 8080 and try again.',
}

export function ConnectivityPage() {
  const [status, setStatus] = useState<keyof typeof messages>('idle')

  async function handleCheck() {
    setStatus('checking')
    setStatus((await checkBackend()) ? 'connected' : 'unavailable')
  }

  return (
    <main className="mx-auto mt-[12vh] max-w-xl px-4">
      <h1 className="mb-6 text-4xl font-bold tracking-tight sm:text-5xl">
        QuerySense AI
      </h1>
      <nav
        aria-label="Account"
        className="mb-5 flex gap-4 text-sm font-medium text-primary"
      >
        <Link className="underline" to="/account">
          Your account
        </Link>
        <Link className="underline" to="/register">
          Create an account
        </Link>
      </nav>
      <section
        className="rounded-xl border border-border bg-card p-6"
        aria-labelledby="connection-heading"
      >
        <h2 id="connection-heading" className="text-xl font-semibold">
          Backend connection
        </h2>
        <p role="status" className="mt-2 mb-4">
          {messages[status]}
        </p>
        <Button
          type="button"
          onClick={handleCheck}
          disabled={status === 'checking'}
        >
          Check connection
        </Button>
      </section>
    </main>
  )
}
