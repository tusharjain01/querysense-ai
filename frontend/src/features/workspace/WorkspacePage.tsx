import { useEffect, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import axios from 'axios'
import {
  Menu,
  Moon,
  PanelLeftClose,
  PanelLeftOpen,
  Sun,
} from 'kubai-icons-react/line'
import { Dialog } from 'radix-ui'
import { Link } from 'react-router'
import { Button } from '@/components/ui/button'
import { logout } from '@/features/auth/authClient'
import { FirstSignInTour } from '@/features/onboarding/FirstSignInTour'
import { useAuthStore } from '@/features/auth/authStore'
import { ChatPane } from './ChatPane'
import { ConversationSidebar } from './ConversationSidebar'
import {
  createConversation,
  deleteConversation,
  getConversation,
  listConversations,
  listMessages,
  renameConversation,
  sendMessage,
  workspaceErrorMessage,
} from './workspaceApi'
import { useWorkspaceStore } from './workspaceStore'
import type { Conversation } from './workspaceTypes'

const WORKSPACE_LINKS = [
  { to: '/history', label: 'History' },
  { to: '/schema', label: 'Schema' },
  { to: '/settings', label: 'Settings' },
  { to: '/account', label: 'Account' },
]

export function WorkspacePage() {
  const queryClient = useQueryClient()
  const session = useAuthStore((s) => s.session)
  const {
    theme,
    sidebarOpen,
    mobileDrawerOpen,
    activeConversationId,
    turnOutcomes,
    toggleTheme,
    setSidebarOpen,
    setMobileDrawerOpen,
    setActiveConversationId,
    recordTurnOutcome,
    resetWorkspace,
  } = useWorkspaceStore()

  useEffect(() => {
    const desktop = window.matchMedia('(min-width: 48rem)')
    const closeOnDesktop = () => {
      if (desktop.matches) setMobileDrawerOpen(false)
    }
    closeOnDesktop()
    desktop.addEventListener('change', closeOnDesktop)
    return () => desktop.removeEventListener('change', closeOnDesktop)
  }, [setMobileDrawerOpen])

  const [pendingMessage, setPendingMessage] = useState<{
    conversationId: string | null
    content: string
  } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const inFlightRef = useRef(false)

  useEffect(() => {
    document.documentElement.classList.toggle('dark', theme === 'dark')
  }, [theme])

  const conversationsQuery = useQuery({
    queryKey: ['conversations'],
    queryFn: listConversations,
  })

  const conversations = conversationsQuery.data?.conversations ?? []

  useEffect(() => {
    const first = conversations[0]
    if (!activeConversationId && first) {
      setActiveConversationId(first.id)
    }
  }, [activeConversationId, conversations, setActiveConversationId])

  const activeConversationQuery = useQuery({
    queryKey: ['conversation', activeConversationId],
    queryFn: () => getConversation(activeConversationId!),
    enabled: Boolean(activeConversationId),
  })

  const messagesQuery = useQuery({
    queryKey: ['messages', activeConversationId],
    queryFn: () => listMessages(activeConversationId!),
    enabled: Boolean(activeConversationId),
  })

  const createMutation = useMutation({
    mutationFn: (title: string) => createConversation(title),
    onSuccess: (created) => {
      queryClient.setQueryData<{
        conversations: Conversation[]
        hasMore: boolean
      }>(['conversations'], (prev) => ({
        conversations: [created, ...(prev?.conversations ?? [])],
        hasMore: prev?.hasMore ?? false,
      }))
      queryClient.setQueryData(['conversation', created.id], created)
      setActiveConversationId(created.id)
      setError(null)
    },
    onError: (err) => setError(workspaceErrorMessage(err)),
  })

  const renameMutation = useMutation({
    mutationFn: (args: { id: string; title: string; version: number }) =>
      renameConversation(args.id, args.title, args.version),
    onSuccess: (updated) => {
      queryClient.setQueryData(['conversation', updated.id], updated)
      void queryClient.invalidateQueries({ queryKey: ['conversations'] })
      setError(null)
    },
    onError: (err) => {
      setError(workspaceErrorMessage(err))
      if (
        axios.isAxiosError<{ code?: string }>(err) &&
        err.response?.data?.code === 'SESSION_VERSION_CONFLICT'
      ) {
        void queryClient.invalidateQueries({ queryKey: ['conversations'] })
        if (activeConversationId) {
          void queryClient.invalidateQueries({
            queryKey: ['conversation', activeConversationId],
          })
        }
      }
    },
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => deleteConversation(id),
    onSuccess: (_void, deletedId) => {
      if (activeConversationId === deletedId) {
        setActiveConversationId(null)
      }
      void queryClient.invalidateQueries({ queryKey: ['conversations'] })
      setError(null)
    },
    onError: (err) => setError(workspaceErrorMessage(err)),
  })

  const sendMutation = useMutation({
    mutationFn: async (content: string) => {
      let target = activeConversationQuery.data
      if (!target && activeConversationId) {
        target = await getConversation(activeConversationId)
      }
      if (!target) {
        const title = content.slice(0, 60).trim() || 'New conversation'
        target = await createConversation(title)
        queryClient.setQueryData(['conversation', target.id], target)
        setPendingMessage({ conversationId: target.id, content })
        setActiveConversationId(target.id)
      }
      return sendMessage({
        conversationId: target.id,
        content,
        expectedVersion: target.version,
        clientMessageId: crypto.randomUUID(),
      })
    },
    onSuccess: (outcome) => {
      const convId = outcome.conversation.id
      recordTurnOutcome(outcome.userMessage.turnId, outcome)
      queryClient.setQueryData(['conversation', convId], outcome.conversation)
      void queryClient.invalidateQueries({ queryKey: ['conversations'] })
      void queryClient.invalidateQueries({ queryKey: ['messages', convId] })
      setError(null)
    },
    onError: (err) => {
      setError(workspaceErrorMessage(err))
      void queryClient.invalidateQueries({ queryKey: ['conversations'] })
      if (activeConversationId) {
        void queryClient.invalidateQueries({
          queryKey: ['conversation', activeConversationId],
        })
        void queryClient.invalidateQueries({
          queryKey: ['messages', activeConversationId],
        })
      }
    },
    onSettled: () => {
      inFlightRef.current = false
      setPendingMessage(null)
    },
  })

  function handleSendMessage(content: string) {
    const trimmed = content.trim()
    if (!trimmed || inFlightRef.current || sendMutation.isPending) return
    inFlightRef.current = true
    setPendingMessage({
      conversationId: activeConversationId,
      content: trimmed,
    })
    setError(null)
    sendMutation.mutate(trimmed)
  }

  async function handleSignOut() {
    await logout()
    queryClient.clear()
    resetWorkspace()
  }

  const activeConversation =
    activeConversationQuery.data ??
    conversations.find((c) => c.id === activeConversationId) ??
    null

  return (
    <Dialog.Root open={mobileDrawerOpen} onOpenChange={setMobileDrawerOpen}>
      <div className="flex h-dvh overflow-hidden bg-background text-foreground">
        {session && (
          <FirstSignInTour key={session.user.id} userId={session.user.id} />
        )}
        {sidebarOpen && (
          <div className="hidden w-72 shrink-0 md:flex">
            <ConversationSidebar
              conversations={conversations}
              activeId={activeConversationId}
              loading={conversationsQuery.isLoading}
              userEmail={session?.user.email}
              onSelect={(id) => {
                setError(null)
                setActiveConversationId(id)
              }}
              onCreate={() => createMutation.mutate('New conversation')}
              onRename={async (id, title, version) => {
                await renameMutation.mutateAsync({ id, title, version })
              }}
              onDelete={async (id) => {
                await deleteMutation.mutateAsync(id)
              }}
              onSignOut={() => void handleSignOut()}
            />
          </div>
        )}

        <Dialog.Portal>
          <Dialog.Overlay className="fixed inset-0 z-40 bg-black/50 md:hidden" />
          <Dialog.Content
            aria-describedby={undefined}
            className="fixed inset-y-0 left-0 z-50 flex h-dvh w-[min(19rem,calc(100%-2rem))] flex-col bg-card shadow-xl md:hidden"
          >
            <Dialog.Title className="sr-only">
              Workspace navigation
            </Dialog.Title>
            <nav
              aria-label="Workspace pages"
              className="grid shrink-0 grid-cols-2 gap-1 border-b border-border p-2"
            >
              {WORKSPACE_LINKS.map(({ to, label }) => (
                <Dialog.Close key={to} asChild>
                  <Link
                    data-kubai-trigger=""
                    to={to}
                    className="flex min-h-11 items-center rounded-md px-2 text-sm hover:bg-muted"
                  >
                    {label}
                  </Link>
                </Dialog.Close>
              ))}
            </nav>
            <ConversationSidebar
              conversations={conversations}
              activeId={activeConversationId}
              loading={conversationsQuery.isLoading}
              userEmail={session?.user.email}
              onSelect={(id) => {
                setError(null)
                setActiveConversationId(id)
                setMobileDrawerOpen(false)
              }}
              onCreate={() => {
                createMutation.mutate('New conversation')
                setMobileDrawerOpen(false)
              }}
              onRename={async (id, title, version) => {
                await renameMutation.mutateAsync({ id, title, version })
              }}
              onDelete={async (id) => {
                await deleteMutation.mutateAsync(id)
              }}
              onSignOut={() => void handleSignOut()}
              onCloseMobile={() => setMobileDrawerOpen(false)}
            />
          </Dialog.Content>
        </Dialog.Portal>

        <div className="flex min-w-0 flex-1 flex-col">
          <header className="flex items-center justify-between gap-2 border-b border-border bg-card px-2 py-2 sm:px-4">
            <div className="flex min-w-0 items-center gap-2">
              <Dialog.Trigger asChild>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon"
                  aria-label="Open navigation menu"
                  className="size-11 shrink-0 md:hidden"
                >
                  <Menu trigger="parent" className="h-4 w-4" />
                </Button>
              </Dialog.Trigger>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label={sidebarOpen ? 'Collapse sidebar' : 'Expand sidebar'}
                onClick={() => setSidebarOpen(!sidebarOpen)}
                className="hidden md:inline-flex"
              >
                {sidebarOpen ? (
                  <PanelLeftClose trigger="parent" className="h-4 w-4" />
                ) : (
                  <PanelLeftOpen trigger="parent" className="h-4 w-4" />
                )}
              </Button>
              <div className="min-w-0">
                <h2 className="truncate text-sm font-semibold">
                  {activeConversation?.title ?? 'Analytics Workspace'}
                </h2>
                {activeConversation && (
                  <p className="truncate text-[11px] text-muted-foreground">
                    Status: {activeConversation.status} · v
                    {activeConversation.version}
                  </p>
                )}
              </div>
            </div>

            <div className="flex shrink-0 items-center gap-1">
              <nav
                aria-label="Workspace pages"
                className="hidden items-center gap-1 md:flex"
              >
                {WORKSPACE_LINKS.map(({ to, label }) => (
                  <Link
                    data-kubai-trigger=""
                    key={to}
                    to={to}
                    className="rounded-md px-2.5 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted hover:text-foreground"
                  >
                    {label}
                  </Link>
                ))}
              </nav>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label={
                  theme === 'light'
                    ? 'Switch to dark theme'
                    : 'Switch to light theme'
                }
                className="size-11 md:size-9"
                onClick={toggleTheme}
              >
                {theme === 'light' ? (
                  <Moon trigger="parent" className="h-4 w-4" />
                ) : (
                  <Sun trigger="parent" className="h-4 w-4" />
                )}
              </Button>
            </div>
          </header>

          <ChatPane
            hasConversation={Boolean(activeConversationId)}
            messages={messagesQuery.data?.messages ?? []}
            outcomesByTurn={turnOutcomes}
            loadingMessages={messagesQuery.isLoading}
            sending={sendMutation.isPending}
            pendingContent={
              pendingMessage &&
              pendingMessage.conversationId === activeConversationId
                ? pendingMessage.content
                : undefined
            }
            error={error}
            onSubmitMessage={handleSendMessage}
            onDismissError={() => setError(null)}
          />
        </div>
      </div>
    </Dialog.Root>
  )
}
