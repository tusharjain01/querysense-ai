import { lazy, Suspense, useState } from 'react'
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
const SettingsPage = lazy(() =>
  import('@/features/insights/SettingsPage').then(({ SettingsPage }) => ({
    default: SettingsPage,
  })),
)
const SchemaExplorerPage = lazy(() =>
  import('@/features/insights/SchemaExplorerPage').then(
    ({ SchemaExplorerPage }) => ({
      default: SchemaExplorerPage,
    }),
  ),
)
const WorkspacePage = lazy(() =>
  import('@/features/workspace/WorkspacePage').then(({ WorkspacePage }) => ({
    default: WorkspacePage,
  })),
)
const QueryHistoryPage = lazy(() =>
  import('@/features/insights/QueryHistoryPage').then(
    ({ QueryHistoryPage }) => ({
      default: QueryHistoryPage,
    }),
  ),
)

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
      <Suspense fallback={<p role="status">Loading page…</p>}>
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
                <Link
                  className="mt-4 inline-block text-primary underline"
                  to="/"
                >
                  Return to QuerySense AI
                </Link>
              </main>
            }
          />
        </Routes>
      </Suspense>
    </QueryClientProvider>
  )
}
