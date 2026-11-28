import { create } from 'zustand'

export type UserProfile = { id: string; email: string }
export type AccessSession = {
  accessToken: string
  expiresIn: number
  user: UserProfile
}

type AuthState = {
  status: 'checking' | 'guest' | 'authenticated'
  session: AccessSession | null
  notice: string | null
  setSession: (session: AccessSession | null, notice?: string) => void
}

export const useAuthStore = create<AuthState>((set) => ({
  status: 'checking',
  session: null,
  notice: null,
  setSession: (session, notice) =>
    set({
      session,
      status: session ? 'authenticated' : 'guest',
      notice: notice ?? null,
    }),
}))
