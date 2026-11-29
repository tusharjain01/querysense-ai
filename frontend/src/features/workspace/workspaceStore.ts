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

type WorkspaceUiState = {
  theme: Theme
  sidebarOpen: boolean
  mobileDrawerOpen: boolean
  activeConversationId: string | null
  turnOutcomes: Record<string, SendMessageOutcome>
  toggleTheme: () => void
  setSidebarOpen: (open: boolean) => void
  setMobileDrawerOpen: (open: boolean) => void
  setActiveConversationId: (id: string | null) => void
  recordTurnOutcome: (turnId: string, outcome: SendMessageOutcome) => void
  resetWorkspace: () => void
}

export const useWorkspaceStore = create<WorkspaceUiState>((set) => ({
  theme: initialTheme(),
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
