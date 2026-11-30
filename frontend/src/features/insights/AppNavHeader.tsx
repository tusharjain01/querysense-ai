import { useEffect } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import {
  BookOpen,
  History,
  MessageSquare,
  Moon,
  Settings,
  Sun,
} from 'kubai-icons-react/line'
import { Link, useLocation } from 'react-router'
import { Button } from '@/components/ui/button'
import { logout } from '@/features/auth/authClient'
import { useWorkspaceStore } from '@/features/workspace/workspaceStore'

const NAV_ITEMS = [
  { to: '/workspace', label: 'Workspace', icon: MessageSquare },
  { to: '/history', label: 'History', icon: History },
  { to: '/schema', label: 'Schema', icon: BookOpen },
  { to: '/settings', label: 'Settings', icon: Settings },
]

export function AppNavHeader({ title }: { title: string }) {
  const location = useLocation()
  const queryClient = useQueryClient()
  const { theme, toggleTheme, resetWorkspace } = useWorkspaceStore()

  useEffect(() => {
    document.documentElement.classList.toggle('dark', theme === 'dark')
  }, [theme])

  async function handleSignOut() {
    await logout()
    queryClient.clear()
    resetWorkspace()
  }

  return (
    <header className="border-b border-border bg-card">
      <div className="mx-auto flex max-w-6xl flex-wrap items-center justify-between gap-3 px-4 py-3">
        <div className="flex items-center gap-4">
          <Link
            data-kubai-trigger=""
            to="/workspace"
            className="text-sm font-semibold tracking-tight text-foreground"
          >
            QuerySense AI
          </Link>
          <span className="text-xs text-muted-foreground">/ {title}</span>
        </div>

        <nav
          aria-label="Primary navigation"
          className="flex flex-wrap items-center gap-1"
        >
          {NAV_ITEMS.map(({ to, label, icon: Icon }) => {
            const active = location.pathname === to
            return (
              <Link
                data-kubai-trigger=""
                key={to}
                to={to}
                className={`inline-flex min-h-11 items-center gap-1.5 rounded-md px-2.5 sm:min-h-8 text-xs font-medium transition-colors ${
                  active
                    ? 'bg-primary text-primary-foreground'
                    : 'text-muted-foreground hover:bg-muted hover:text-foreground'
                }`}
              >
                <Icon
                  trigger="parent"
                  className="h-3.5 w-3.5"
                  aria-hidden="true"
                />
                {label}
              </Link>
            )
          })}
          <Button
            type="button"
            variant="ghost"
            size="icon"
            aria-label={
              theme === 'dark'
                ? 'Switch to light theme'
                : 'Switch to dark theme'
            }
            onClick={toggleTheme}
          >
            {theme === 'dark' ? (
              <Sun trigger="parent" className="h-4 w-4" />
            ) : (
              <Moon trigger="parent" className="h-4 w-4" />
            )}
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => void handleSignOut()}
          >
            Sign out
          </Button>
        </nav>
      </div>
    </header>
  )
}
