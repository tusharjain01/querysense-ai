import { Link } from 'react-router'
import { Button } from '@/components/ui/button'
import { useAuthStore } from '@/features/auth/authStore'
import { useWorkspaceStore } from '@/features/workspace/workspaceStore'
import { AppNavHeader } from './AppNavHeader'

const PAGE_SIZE_OPTIONS = [10, 20, 50]

export function SettingsPage() {
  const session = useAuthStore((s) => s.session)
  const {
    theme,
    historyPageSize,
    showSqlByDefault,
    setTheme,
    setHistoryPageSize,
    setShowSqlByDefault,
  } = useWorkspaceStore()

  return (
    <div className="min-h-screen bg-background text-foreground">
      <AppNavHeader title="Settings" />
      <main className="mx-auto max-w-3xl space-y-6 px-4 py-8">
        <div>
          <h1 className="text-2xl font-semibold">Preferences & Settings</h1>
          <p className="mt-1 text-sm text-muted-foreground">
            Customize your local workspace appearance and query history
            defaults.
          </p>
        </div>

        <section className="rounded-lg border border-border bg-card p-5 space-y-4">
          <h2 className="text-base font-semibold">Appearance</h2>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <p className="text-sm font-medium">Theme</p>
              <p className="text-xs text-muted-foreground">
                Saved locally in your browser.
              </p>
            </div>
            <div
              className="flex gap-2"
              role="group"
              aria-label="Theme selection"
            >
              <Button
                type="button"
                variant={theme === 'light' ? 'default' : 'outline'}
                size="sm"
                onClick={() => setTheme('light')}
              >
                Light
              </Button>
              <Button
                type="button"
                variant={theme === 'dark' ? 'default' : 'outline'}
                size="sm"
                onClick={() => setTheme('dark')}
              >
                Dark
              </Button>
            </div>
          </div>
        </section>

        <section className="rounded-lg border border-border bg-card p-5 space-y-4">
          <h2 className="text-base font-semibold">Query History & Workspace</h2>

          <div className="flex flex-wrap items-center justify-between gap-3">
            <label htmlFor="history-page-size" className="space-y-0.5">
              <span className="block text-sm font-medium">
                Default history page size
              </span>
              <span className="block text-xs text-muted-foreground">
                Number of rows requested per page in Query History.
              </span>
            </label>
            <select
              id="history-page-size"
              value={historyPageSize}
              onChange={(e) => setHistoryPageSize(Number(e.target.value))}
              className="rounded-md border border-input bg-background px-3 py-1.5 text-sm"
            >
              {PAGE_SIZE_OPTIONS.map((size) => (
                <option key={size} value={size}>
                  {size} per page
                </option>
              ))}
            </select>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border pt-4">
            <div>
              <p className="text-sm font-medium">
                Expand SQL preview by default
              </p>
              <p className="text-xs text-muted-foreground">
                Automatically show generated SQL in query detail panels.
              </p>
            </div>
            <Button
              type="button"
              role="switch"
              aria-checked={showSqlByDefault}
              variant={showSqlByDefault ? 'default' : 'outline'}
              size="sm"
              onClick={() => setShowSqlByDefault(!showSqlByDefault)}
            >
              {showSqlByDefault ? 'Enabled' : 'Disabled'}
            </Button>
          </div>
        </section>

        <section className="rounded-lg border border-border bg-card p-5 space-y-2">
          <h2 className="text-base font-semibold">Account</h2>
          <p className="text-sm text-muted-foreground">
            Signed in as{' '}
            <span className="font-medium text-foreground">
              {session?.user.email ?? 'Unknown user'}
            </span>
          </p>
          <div className="pt-1">
            <Link
              to="/account"
              className="text-xs font-medium text-primary underline"
            >
              View session details
            </Link>
          </div>
        </section>
      </main>
    </div>
  )
}
