# Frontend design

React + TypeScript strict + Vite + Tailwind + shadcn/ui + Lucide; React Router, TanStack Query, Axios, Zustand for UI only, React Hook Form/Zod, Recharts, TanStack Table. Verify compatible versions and lockfile. Indigo accent #6366F1, neutral surfaces, light/dark themes, accessible contrast. Responsive sidebar collapses on mobile.

## Routes
/ landing; /login; /register; /app new chat; /app/chat/:id; /app/history; /app/schema; /app/settings; not-found fallback. Protected routes wait for auth bootstrap. App layout: sidebar new/rename/delete/search chats, main chat, header theme/profile. Welcome screen example prompts (real requests on click).

## Feature folders
src/app (router/providers/queryClient), components/ui and shared, features/auth, chat, conversations, results, history, schema, settings, layouts, services/apiClient, stores/authStore/uiStore, types. Each feature owns api, hooks, types and components. Keep generated API types aligned with OpenAPI.

## Chat behavior
ConversationSidebar, ChatContainer, MessageList, UserMessage, AssistantMessage, ChatInput, ClarificationCard, ProcessingIndicator, QueryResultCard, ResultTable, ResultChart, SqlPreview, AssumptionsPanel, QueryMetrics, ExportButton. Textarea Enter submits, Shift+Enter newline; accessible labels and focus. Generate clientMessageId once per submission and retain for network retry. Disable concurrent submission per conversation, not entire app. Display actual generic loading state; no fake backend stage indicators. On stale version refetch and prompt user; do not silently overwrite. On refresh restore durable messages/snapshots. Option click sends clarificationId/selectedOptionId/version; free-text clarification sends id/message/version. Disable stale cards.

## State
TanStack Query for conversations/messages/results/history/schema; invalidate affected keys on mutation; clear private caches at logout. Access token in memory; single-flight refresh with one retry; never persist tokens in localStorage. UI preferences/theme/sidebar may persist. Local component state for draft. Use discriminated union for response variants. Handle 401,403,404,409,429,503,504 and network failures explicitly.

## Results
Tabs Table/Chart/SQL. Table always available, dynamic typed columns, sorting/pagination on bounded snapshot; decimal display preserve precision. Chart only if compatible: one numeric value KPI, category+numeric bar, time+numeric line, small nonnegative distribution pie; no chart for unsuitable results. Convert to number only for plotting with precision warning if necessary. SQL copy template; assumptions and measured metrics; null displayed as em dash, empty result distinct from error. Export authorized snapshot via backend; no hardcoded real-mode rows. Show mock-mode badge and label benchmark illustrations.

## Quality
Keyboard/focus navigation, screen-reader announcements for new answers, reduced motion, mobile horizontal table scroll, contrast and loading/empty/error states. Vitest + React Testing Library for components; Playwright for login, clarification, follow-up, reload, export and errors. Run npm ci, lint, typecheck, test, build.

## Running and verifying the workspace (Phase 13)

1. Start PostgreSQL and Redis (`docker compose up -d --wait`) and the backend API in deterministic mock LLM mode (`cd backend && ./mvnw spring-boot:run`).
2. Start the frontend dev server (`cd frontend && npm ci && npm run dev`) and open `http://127.0.0.1:5173`.
3. Register or sign in at `/login` to enter `/workspace`.
4. Click an example prompt (e.g., `"Show analytics"`), answer the clarification options (`List` -> `Orders`), inspect the **Table** (sort/paginate), **Chart**, and **SQL** (highlight/copy) tabs, click **Export CSV**, and reload the page to verify conversation history is preserved.
5. Run automated checks from `frontend/`: `npm run format:check && npm run lint && npm run typecheck && npm test && npm run build`. With both backend and Vite running, run Playwright via `npx playwright test`.
