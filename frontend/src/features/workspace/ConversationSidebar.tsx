import { useState } from 'react'
import {
  Check,
  LogOut,
  MessageSquare,
  Pencil,
  Plus,
  Search,
  Trash2,
  X,
} from 'lucide-react'
import { Button } from '@/components/ui/button'
import type { Conversation } from './workspaceTypes'

type Props = {
  conversations: Conversation[]
  activeId: string | null
  loading: boolean
  userEmail?: string
  onSelect: (id: string) => void
  onCreate: () => void
  onRename: (id: string, title: string, version: number) => Promise<void>
  onDelete: (id: string) => Promise<void>
  onSignOut: () => void
  onCloseMobile?: () => void
}

export function ConversationSidebar({
  conversations,
  activeId,
  loading,
  userEmail,
  onSelect,
  onCreate,
  onRename,
  onDelete,
  onSignOut,
  onCloseMobile,
}: Props) {
  const [search, setSearch] = useState('')
  const [editingId, setEditingId] = useState<string | null>(null)
  const [draftTitle, setDraftTitle] = useState('')

  const filtered = conversations.filter((conv) =>
    conv.title.toLowerCase().includes(search.trim().toLowerCase()),
  )

  async function commitRename(conv: Conversation) {
    const trimmed = draftTitle.trim()
    setEditingId(null)
    if (!trimmed || trimmed === conv.title) return
    await onRename(conv.id, trimmed, conv.version)
  }

  return (
    <aside
      aria-label="Conversation history"
      className="flex h-full w-72 flex-col border-r border-border bg-card text-card-foreground"
    >
      <div className="flex items-center justify-between gap-2 border-b border-border px-4 py-3">
        <div className="flex items-center gap-2">
          <span className="inline-flex h-7 w-7 items-center justify-center rounded-md bg-primary text-xs font-bold text-primary-foreground">
            QS
          </span>
          <span className="font-semibold tracking-tight">QuerySense AI</span>
        </div>
        {onCloseMobile && (
          <Button
            type="button"
            variant="ghost"
            size="icon"
            aria-label="Close navigation menu"
            onClick={onCloseMobile}
            className="md:hidden"
          >
            <X className="h-4 w-4" />
          </Button>
        )}
      </div>

      <div className="space-y-2 p-3">
        <Button
          type="button"
          className="w-full justify-start gap-2"
          onClick={onCreate}
        >
          <Plus className="h-4 w-4" />
          New conversation
        </Button>
        <div className="relative">
          <Search className="pointer-events-none absolute top-2.5 left-2.5 h-4 w-4 text-muted-foreground" />
          <input
            type="search"
            aria-label="Search conversations"
            placeholder="Search conversations…"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            className="w-full rounded-md border border-border bg-background py-1.5 pr-3 pl-8 text-sm outline-none focus:border-primary focus:ring-1 focus:ring-ring"
          />
        </div>
      </div>

      <nav className="flex-1 space-y-1 overflow-y-auto px-2 py-1">
        {loading && (
          <p className="px-2 py-4 text-xs text-muted-foreground" role="status">
            Loading conversations…
          </p>
        )}
        {!loading && filtered.length === 0 && (
          <p className="px-2 py-4 text-xs text-muted-foreground">
            {search
              ? 'No matching conversations.'
              : 'No conversations yet. Start a new one above.'}
          </p>
        )}
        {filtered.map((conv) => {
          const isActive = conv.id === activeId
          const isEditing = editingId === conv.id
          return (
            <div
              key={conv.id}
              className={`group flex items-center gap-1 rounded-md px-2 py-1.5 text-sm transition-colors ${
                isActive
                  ? 'bg-secondary text-secondary-foreground font-medium'
                  : 'hover:bg-muted text-foreground'
              }`}
            >
              {isEditing ? (
                <form
                  className="flex flex-1 items-center gap-1"
                  onSubmit={(e) => {
                    e.preventDefault()
                    void commitRename(conv)
                  }}
                >
                  <input
                    aria-label="Rename conversation title"
                    autoFocus
                    value={draftTitle}
                    maxLength={200}
                    onChange={(e) => setDraftTitle(e.target.value)}
                    onKeyDown={(e) => {
                      if (e.key === 'Escape') setEditingId(null)
                    }}
                    className="min-w-0 flex-1 rounded border border-primary bg-background px-1.5 py-0.5 text-xs outline-none"
                  />
                  <button
                    type="submit"
                    aria-label="Save title"
                    className="rounded p-1 hover:bg-background"
                  >
                    <Check className="h-3.5 w-3.5 text-primary" />
                  </button>
                  <button
                    type="button"
                    aria-label="Cancel rename"
                    onClick={() => setEditingId(null)}
                    className="rounded p-1 hover:bg-background"
                  >
                    <X className="h-3.5 w-3.5" />
                  </button>
                </form>
              ) : (
                <>
                  <button
                    type="button"
                    onClick={() => onSelect(conv.id)}
                    className="flex min-w-0 flex-1 items-center gap-2 text-left"
                  >
                    <MessageSquare className="h-4 w-4 shrink-0 text-muted-foreground" />
                    <span className="truncate">{conv.title}</span>
                  </button>
                  <button
                    type="button"
                    aria-label={`Rename ${conv.title}`}
                    onClick={() => {
                      setEditingId(conv.id)
                      setDraftTitle(conv.title)
                    }}
                    className="rounded p-1 opacity-0 transition-opacity group-hover:opacity-100 focus:opacity-100 hover:bg-background"
                  >
                    <Pencil className="h-3.5 w-3.5 text-muted-foreground" />
                  </button>
                  <button
                    type="button"
                    aria-label={`Delete ${conv.title}`}
                    onClick={() => void onDelete(conv.id)}
                    disabled={conv.status === 'ANALYZING'}
                    className="rounded p-1 opacity-0 transition-opacity group-hover:opacity-100 focus:opacity-100 hover:bg-background disabled:opacity-40"
                  >
                    <Trash2 className="h-3.5 w-3.5 text-destructive" />
                  </button>
                </>
              )}
            </div>
          )
        })}
      </nav>

      <div className="border-t border-border p-3">
        <div className="flex items-center justify-between gap-2">
          <span className="truncate text-xs text-muted-foreground">
            {userEmail ?? 'Signed in'}
          </span>
          <Button
            type="button"
            variant="ghost"
            size="sm"
            aria-label="Sign out"
            onClick={onSignOut}
            className="gap-1.5 text-xs"
          >
            <LogOut className="h-3.5 w-3.5" />
            Sign out
          </Button>
        </div>
      </div>
    </aside>
  )
}
