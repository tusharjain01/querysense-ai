import { useEffect, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import axios from 'axios'
import { Menu, Moon, PanelLeftClose, PanelLeftOpen, Sun } from 'lucide-react'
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
      if (!target) {
        const title = content.slice(0, 60).trim() || 'New conversation'
        target = await createConversation(title)
        queryClient.setQueryData(['conversation', target.id], target)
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
    },
  })

  function handleSendMessage(content: string) {
    if (inFlightRef.current || sendMutation.isPending) return
    inFlightRef.current = true
    setError(null)
    sendMutation.mutate(content)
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
    <div className="flex h-screen overflow-hidden bg-background text-foreground">
      {session && (
        <FirstSignInTour key={session.user.id} userId={session.user.id} />
      )}
      {sidebarOpen && (
        <div className="hidden md:flex">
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

      {mobileDrawerOpen && (
        <div className="fixed inset-0 z-40 flex md:hidden">
          <div
            className="fixed inset-0 bg-black/50"
            aria-hidden="true"
            onClick={() => setMobileDrawerOpen(false)}
          />
          <div className="relative z-50 flex h-full">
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
              onCloseMobile={() => setMobileDrawerOpen(false)}
            />
          </div>
        </div>
      )}

      <div className="flex min-w-0 flex-1 flex-col">
        <header className="flex items-center justify-between gap-2 border-b border-border bg-card px-4 py-2.5">
          <div className="flex min-w-0 items-center gap-2">
            <Button
              type="button"
              variant="ghost"
              size="icon"
              aria-label="Open navigation menu"
              onClick={() => setMobileDrawerOpen(true)}
              className="md:hidden"
            >
              <Menu className="h-4 w-4" />
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              aria-label={sidebarOpen ? 'Collapse sidebar' : 'Expand sidebar'}
              onClick={() => setSidebarOpen(!sidebarOpen)}
              className="hidden md:inline-flex"
            >
              {sidebarOpen ? (
                <PanelLeftClose className="h-4 w-4" />
              ) : (
                <PanelLeftOpen className="h-4 w-4" />
              )}
            </Button>
            <div className="min-w-0">
              <h2 className="truncate text-sm font-semibold">
                {activeConversation?.title ?? 'Analytics Workspace'}
              </h2>
              {activeConversation && (
                <p className="text-[11px] text-muted-foreground">
                  Status: {activeConversation.status} · v
                  {activeConversation.version}
                </p>
              )}
            </div>
          </div>

          <div className="flex items-center gap-1">
            <Link
              to="/history"
              className="rounded-md px-2.5 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted hover:text-foreground"
            >
              History
            </Link>
            <Link
              to="/schema"
              className="rounded-md px-2.5 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted hover:text-foreground"
            >
              Schema
            </Link>
            <Link
              to="/settings"
              className="rounded-md px-2.5 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted hover:text-foreground"
            >
              Settings
            </Link>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              aria-label={
                theme === 'light'
                  ? 'Switch to dark theme'
                  : 'Switch to light theme'
              }
              onClick={toggleTheme}
            >
              {theme === 'light' ? (
                <Moon className="h-4 w-4" />
              ) : (
                <Sun className="h-4 w-4" />
              )}
            </Button>
            <Link
              to="/account"
              className="rounded-md px-2.5 py-1.5 text-xs font-medium text-muted-foreground hover:bg-muted hover:text-foreground"
            >
              Account
            </Link>
          </div>
        </header>

        <ChatPane
          hasConversation={Boolean(activeConversationId)}
          messages={messagesQuery.data?.messages ?? []}
          outcomesByTurn={turnOutcomes}
          loadingMessages={messagesQuery.isLoading}
          sending={sendMutation.isPending}
          error={error}
          onSubmitMessage={handleSendMessage}
          onDismissError={() => setError(null)}
        />
      </div>
    </div>
  )
}
