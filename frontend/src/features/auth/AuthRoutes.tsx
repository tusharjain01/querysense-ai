import { useEffect, useState } from 'react'
import { Link, Navigate, Outlet, useLocation } from 'react-router'
import { Button } from '@/components/ui/button'
import { AuthForm } from './AuthForm'
import { api, authErrorMessage, logout, refreshSession } from './authClient'
import { useAuthStore, type UserProfile } from './authStore'

export function AuthSessionRoutes() {
  const status = useAuthStore((state) => state.status)
  useEffect(() => {
    if (status === 'checking') void refreshSession()
  }, [status])

  if (status === 'checking') {
    return (
      <main className="mx-auto max-w-md px-4 py-16">
        <p role="status">Checking your session…</p>
      </main>
    )
  }
  return <Outlet />
}

export function SignInPage() {
  const status = useAuthStore((state) => state.status)
  const sessionNotice = useAuthStore((state) => state.notice)
  const location = useLocation()
  if (status === 'authenticated') return <Navigate to="/workspace" replace />
  return (
    <AuthForm
      mode="login"
      notice={
        location.state?.registered
          ? 'Account created. Sign in to continue.'
          : sessionNotice
      }
    />
  )
}

export function RegistrationPage() {
  const status = useAuthStore((state) => state.status)
  return status === 'authenticated' ? (
    <Navigate to="/workspace" replace />
  ) : (
    <AuthForm mode="register" />
  )
}

export function RequireAuth() {
  const session = useAuthStore((state) => state.session)
  return session ? <Outlet /> : <Navigate to="/login" replace />
}

export function AccountPage() {
  const [user, setUser] = useState<UserProfile | null>(null)
  const [working, setWorking] = useState(false)
  const [failure, setFailure] = useState<string | null>(null)
  const [loadingProfile, setLoadingProfile] = useState(true)

  useEffect(() => {
    const controller = new AbortController()
    void api
      .get<UserProfile>('/auth/me', { signal: controller.signal })
      .then(({ data }) => setUser(data))
      .catch((error: unknown) => {
        if (!controller.signal.aborted) setFailure(authErrorMessage(error))
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoadingProfile(false)
      })
    return () => controller.abort()
  }, [])

  async function signOut() {
    setWorking(true)
    setFailure(null)
    try {
      await logout()
    } catch (error: unknown) {
      setFailure(authErrorMessage(error))
    } finally {
      setWorking(false)
    }
  }

  return (
    <main className="mx-auto max-w-lg px-4 py-16 sm:px-6">
      <Link to="/" className="font-semibold text-primary">
        QuerySense AI
      </Link>
      <section className="mt-5 space-y-4 rounded-xl border border-border bg-card p-6">
        <h1 className="text-2xl font-semibold">Your account</h1>
        {loadingProfile && <p role="status">Loading your profile…</p>}
        {user && <p className="break-words">{user.email}</p>}
        {failure && (
          <p role="alert" className="text-sm text-destructive">
            {failure}
          </p>
        )}
        <div className="flex flex-wrap gap-3">
          <Link
            to="/workspace"
            className="inline-flex items-center rounded-md bg-primary px-4 py-2 text-sm font-medium text-primary-foreground hover:opacity-90"
          >
            Open workspace
          </Link>
          <Button type="button" onClick={signOut} disabled={working}>
            {working ? 'Signing out…' : 'Sign out'}
          </Button>
        </div>
      </section>
    </main>
  )
}
