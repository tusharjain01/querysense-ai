import { lazy, Suspense, useState } from 'react'
import { zodResolver } from '@hookform/resolvers/zod'
import { useForm } from 'react-hook-form'
import { Link, useNavigate } from 'react-router'
import { z } from 'zod'
import { Button } from '@/components/ui/button'
import { authErrorMessage, login, registerAccount } from './authClient'

const QueryPreview = lazy(() => import('./QueryPreview'))

const email = z
  .string()
  .trim()
  .max(254)
  .pipe(z.email('Enter a valid email address.'))
const password = z
  .string()
  .refine((value) => value.trim().length > 0, 'Enter your password.')
  .refine(
    (value) => new TextEncoder().encode(value).length <= 72,
    'Use a password of at most 72 UTF-8 bytes.',
  )
const loginSchema = z.object({ email, password })
const registrationSchema = z.object({
  email,
  password: password.refine(
    (value) => value.length >= 12,
    'Use at least 12 characters.',
  ),
})
type FormValues = z.input<typeof loginSchema>

const inputClass =
  'min-h-11 w-full rounded-md border border-border bg-background px-3 py-2 text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none aria-invalid:border-destructive'

export function AuthForm({
  mode,
  notice,
}: {
  mode: 'login' | 'register'
  notice?: string | null
}) {
  const registering = mode === 'register'
  const navigate = useNavigate()
  const [failure, setFailure] = useState<string | null>(null)
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({
    resolver: zodResolver(registering ? registrationSchema : loginSchema),
    defaultValues: { email: '', password: '' },
  })

  const submit = handleSubmit(async (credentials) => {
    setFailure(null)
    try {
      if (registering) {
        await registerAccount(credentials)
        navigate('/login', { replace: true, state: { registered: true } })
      } else {
        await login(credentials)
      }
    } catch (error: unknown) {
      setFailure(authErrorMessage(error))
    }
  })

  return (
    <main className="auth-layout mx-auto grid min-h-svh max-w-6xl items-start">
      <header className="min-w-0 space-y-5">
        <Link
          to="/"
          className="inline-flex min-h-11 items-center font-semibold tracking-tight text-primary"
        >
          QuerySense AI
        </Link>
        <h1 className="auth-title max-w-2xl font-semibold tracking-tight text-balance">
          Ask questions about your data in plain English
        </h1>
        <p className="max-w-md leading-relaxed text-pretty text-muted-foreground">
          Explore synthetic sales, orders, and products. QuerySense AI asks for
          clarification when needed, then shows the results and the SQL behind
          them.
        </p>
        <Suspense fallback={null}>
          <QueryPreview />
        </Suspense>
      </header>
      <section
        aria-labelledby="auth-heading"
        className="w-full min-w-0 border border-border bg-card p-5 sm:p-8"
      >
        <h2 id="auth-heading" className="text-2xl font-semibold tracking-tight">
          {registering ? 'Create an account' : 'Sign in'}
        </h2>
        {notice && (
          <p role="status" className="mt-3 text-sm">
            {notice}
          </p>
        )}
        <form className="mt-6 space-y-4" noValidate onSubmit={submit}>
          <div className="space-y-2">
            <label className="block text-sm font-medium" htmlFor="auth-email">
              Email
            </label>
            <input
              id="auth-email"
              type="email"
              autoComplete="username"
              className={inputClass}
              aria-invalid={!!errors.email}
              aria-describedby={errors.email ? 'email-error' : undefined}
              {...register('email')}
            />
            {errors.email && (
              <p id="email-error" className="text-sm text-destructive">
                {errors.email.message}
              </p>
            )}
          </div>
          <div className="space-y-2">
            <label
              className="block text-sm font-medium"
              htmlFor="auth-password"
            >
              Password
            </label>
            <input
              id="auth-password"
              type="password"
              className={inputClass}
              autoComplete={registering ? 'new-password' : 'current-password'}
              aria-invalid={!!errors.password}
              aria-describedby={errors.password ? 'password-error' : undefined}
              {...register('password')}
            />
            {errors.password && (
              <p id="password-error" className="text-sm text-destructive">
                {errors.password.message}
              </p>
            )}
          </div>
          {failure && (
            <p role="alert" className="text-sm text-destructive">
              {failure}
            </p>
          )}
          <Button
            type="submit"
            className="min-h-11 w-full"
            disabled={isSubmitting}
          >
            {isSubmitting
              ? registering
                ? 'Creating account…'
                : 'Signing in…'
              : registering
                ? 'Create account'
                : 'Sign in'}
          </Button>
        </form>
        <p className="mt-5 text-sm">
          {registering ? 'Already have an account? ' : 'New to QuerySense AI? '}
          <Link
            className="font-medium text-primary underline"
            to={registering ? '/login' : '/register'}
          >
            {registering ? 'Sign in' : 'Create an account'}
          </Link>
        </p>
      </section>
    </main>
  )
}
