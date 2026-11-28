import { Link, Route, Routes } from 'react-router'
import {
  AccountPage,
  AuthSessionRoutes,
  RegistrationPage,
  RequireAuth,
  SignInPage,
} from '@/features/auth/AuthRoutes'
import { ConnectivityPage } from '@/features/connectivity/ConnectivityPage'

export function App() {
  return (
    <Routes>
      <Route path="/" element={<ConnectivityPage />} />
      <Route element={<AuthSessionRoutes />}>
        <Route path="/login" element={<SignInPage />} />
        <Route path="/register" element={<RegistrationPage />} />
        <Route element={<RequireAuth />}>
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
  )
}
