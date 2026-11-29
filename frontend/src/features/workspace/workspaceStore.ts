import { create } from 'zustand'
import type { SendMessageOutcome } from './workspaceTypes'

type Theme = 'light' | 'dark'

function initialTheme(): Theme {
  if (typeof window === 'undefined') return 'light'
  const storage = window.localStorage
  const stored =
    storage && typeof storage.getItem === 'function'
      ? storage.getItem('querysense-theme')
      : null
  if (stored === 'dark' || stored === 'light') return stored
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches
    ? 'dark'
    : 'light'
}

function applyTheme(theme: Theme) {
  if (typeof document !== 'undefined') {
    document.documentElement.classList.toggle('dark', theme === 'dark')
  }
  if (
    typeof window !== 'undefined' &&
    window.localStorage &&
    typeof window.localStorage.setItem === 'function'
  ) {
    window.localStorage.setItem('querysense-theme', theme)
  }
}

function readStoredNumber(key: string, fallback: number): number {
  if (typeof window === 'undefined' || !window.localStorage) return fallback
  const raw = window.localStorage.getItem(key)
  const parsed = raw ? Number(raw) : NaN
  return Number.isFinite(parsed) && parsed >= 10 && parsed <= 100
    ? parsed
    : fallback
}

function readStoredBoolean(key: string, fallback: boolean): boolean {
  if (typeof window === 'undefined' || !window.localStorage) return fallback
  const raw = window.localStorage.getItem(key)
  if (raw === 'true') return true
  if (raw === 'false') return false
  return fallback
}

function writeStored(key: string, value: string) {
  if (
    typeof window !== 'undefined' &&
    window.localStorage &&
    typeof window.localStorage.setItem === 'function'
  ) {
    window.localStorage.setItem(key, value)
  }
}

type WorkspaceUiState = {
  theme: Theme
  historyPageSize: number
  showSqlByDefault: boolean
  sidebarOpen: boolean
  mobileDrawerOpen: boolean
  activeConversationId: string | null
  turnOutcomes: Record<string, SendMessageOutcome>
  toggleTheme: () => void
  setTheme: (theme: Theme) => void
  setHistoryPageSize: (size: number) => void
  setShowSqlByDefault: (show: boolean) => void
  setSidebarOpen: (open: boolean) => void
  setMobileDrawerOpen: (open: boolean) => void
  setActiveConversationId: (id: string | null) => void
  recordTurnOutcome: (turnId: string, outcome: SendMessageOutcome) => void
  resetWorkspace: () => void
}

export const useWorkspaceStore = create<WorkspaceUiState>((set) => ({
  theme: initialTheme(),
  historyPageSize: readStoredNumber('querysense-history-page-size', 20),
  showSqlByDefault: readStoredBoolean('querysense-show-sql', true),
  sidebarOpen: true,
  mobileDrawerOpen: false,
  activeConversationId: null,
  turnOutcomes: {},
  toggleTheme: () =>
    set((state) => {
      const next: Theme = state.theme === 'light' ? 'dark' : 'light'
      applyTheme(next)
      return { theme: next }
    }),
  setTheme: (theme) => {
    applyTheme(theme)
    set({ theme })
  },
  setHistoryPageSize: (size) => {
    const clamped = Math.min(100, Math.max(10, size))
    writeStored('querysense-history-page-size', String(clamped))
    set({ historyPageSize: clamped })
  },
  setShowSqlByDefault: (showSqlByDefault) => {
    writeStored('querysense-show-sql', String(showSqlByDefault))
    set({ showSqlByDefault })
  },
  setSidebarOpen: (sidebarOpen) => set({ sidebarOpen }),
  setMobileDrawerOpen: (mobileDrawerOpen) => set({ mobileDrawerOpen }),
  setActiveConversationId: (activeConversationId) =>
    set({ activeConversationId, mobileDrawerOpen: false }),
  recordTurnOutcome: (turnId, outcome) =>
    set((state) => ({
      turnOutcomes: { ...state.turnOutcomes, [turnId]: outcome },
    })),
  resetWorkspace: () =>
    set({
      activeConversationId: null,
      turnOutcomes: {},
      mobileDrawerOpen: false,
    }),
}))
