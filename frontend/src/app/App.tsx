import { useState } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { Link, Route, Routes } from 'react-router'
import {
  AccountPage,
  AuthSessionRoutes,
  RegistrationPage,
  RequireAuth,
  SignInPage,
} from '@/features/auth/AuthRoutes'
import { ConnectivityPage } from '@/features/connectivity/ConnectivityPage'
import { QueryHistoryPage } from '@/features/insights/QueryHistoryPage'
import { SchemaExplorerPage } from '@/features/insights/SchemaExplorerPage'
import { SettingsPage } from '@/features/insights/SettingsPage'
import { WorkspacePage } from '@/features/workspace/WorkspacePage'

export function App() {
  const [queryClient] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: {
            retry: false,
            staleTime: 10_000,
          },
        },
      }),
  )

  return (
    <QueryClientProvider client={queryClient}>
      <Routes>
        <Route path="/status" element={<ConnectivityPage />} />
        <Route element={<AuthSessionRoutes />}>
          <Route path="/" element={<RegistrationPage />} />
          <Route path="/login" element={<SignInPage />} />
          <Route path="/register" element={<RegistrationPage />} />
          <Route element={<RequireAuth />}>
            <Route path="/workspace" element={<WorkspacePage />} />
            <Route path="/history" element={<QueryHistoryPage />} />
            <Route path="/schema" element={<SchemaExplorerPage />} />
            <Route path="/settings" element={<SettingsPage />} />
            <Route path="/account" element={<AccountPage />} />
          </Route>
        </Route>
        <Route
          path="*"
          element={
            <main className="mx-auto mt-24 max-w-xl px-4">
              <h1 className="text-3xl font-semibold">Page not found</h1>
              <Link className="mt-4 inline-block text-primary underline" to="/">
                Return to QuerySense AI
              </Link>
            </main>
          }
        />
      </Routes>
    </QueryClientProvider>
  )
}
