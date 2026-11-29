import { useState, type KeyboardEvent } from 'react'
import { AlertTriangle, Bot, Send, Sparkles, User } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { ClarificationCard } from './ClarificationCard'
import { ResultCard } from './ResultCard'
import type { Message, SendMessageOutcome } from './workspaceTypes'

const EXAMPLE_QUESTIONS = [
  'Show analytics',
  'What is our total revenue last month?',
  'Top 5 product categories by gross profit',
  'Monthly order count trend this year',
]

type Props = {
  hasConversation: boolean
  messages: Message[]
  outcomesByTurn: Record<string, SendMessageOutcome>
  loadingMessages: boolean
  sending: boolean
  error: string | null
  onSubmitMessage: (content: string) => void
  onDismissError: () => void
}

export function ChatPane({
  hasConversation,
  messages,
  outcomesByTurn,
  loadingMessages,
  sending,
  error,
  onSubmitMessage,
  onDismissError,
}: Props) {
  const [input, setInput] = useState('')

  function submitCurrent() {
    const trimmed = input.trim()
    if (!trimmed || sending) return
    onSubmitMessage(trimmed)
    setInput('')
  }

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault()
      submitCurrent()
    }
  }

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="flex-1 overflow-y-auto px-4 py-6 sm:px-6">
        <div className="mx-auto max-w-3xl space-y-5">
          {loadingMessages && (
            <p
              className="text-center text-sm text-muted-foreground"
              role="status"
            >
              Loading conversation history…
            </p>
          )}

          {!loadingMessages && (!hasConversation || messages.length === 0) && (
            <section
              aria-label="Welcome screen"
              className="rounded-xl border border-border bg-card p-6 text-center shadow-xs"
            >
              <div className="mx-auto flex h-11 w-11 items-center justify-center rounded-full bg-secondary text-primary">
                <Sparkles className="h-5 w-5" />
              </div>
              <h1 className="mt-3 text-xl font-semibold text-foreground">
                Ask a business question
              </h1>
              <p className="mt-1 text-sm text-muted-foreground">
                Query synthetic e-commerce orders, revenue, profit, products,
                and customers using natural language. Ambiguous prompts will ask
                targeted clarifications before running SQL.
              </p>
              <div className="mt-5 grid gap-2 sm:grid-cols-2">
                {EXAMPLE_QUESTIONS.map((example) => (
                  <button
                    key={example}
                    type="button"
                    disabled={sending}
                    onClick={() => onSubmitMessage(example)}
                    className="rounded-lg border border-border bg-background px-3 py-2.5 text-left text-xs font-medium text-foreground transition-colors hover:border-primary hover:bg-secondary/50 disabled:opacity-50"
                  >
                    {example}
                  </button>
                ))}
              </div>
            </section>
          )}

          {messages.map((msg) => {
            const outcome = outcomesByTurn[msg.turnId]
            const isUser = msg.role === 'USER'
            return (
              <article
                key={msg.id}
                aria-label={isUser ? 'User message' : 'Assistant message'}
                className={`flex gap-3 ${isUser ? 'justify-end' : 'justify-start'}`}
              >
                {!isUser && (
                  <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-primary text-primary-foreground">
                    <Bot className="h-4 w-4" />
                  </div>
                )}

                <div
                  className={`min-w-0 max-w-2xl rounded-xl px-4 py-3 text-sm ${
                    isUser
                      ? 'bg-primary text-primary-foreground'
                      : 'w-full border border-border bg-card text-card-foreground'
                  }`}
                >
                  <p className="whitespace-pre-wrap break-words">
                    {msg.content}
                  </p>

                  {!isUser && msg.responseType === 'UNSUPPORTED_QUERY' && (
                    <div
                      role="status"
                      className="mt-2 flex items-center gap-2 rounded-md bg-amber-500/10 px-3 py-2 text-xs text-amber-700 dark:text-amber-300"
                    >
                      <AlertTriangle className="h-4 w-4 shrink-0" />
                      <span>
                        This question is outside the approved analytics catalog.
                      </span>
                    </div>
                  )}

                  {!isUser &&
                    outcome?.kind === 'NEEDS_CLARIFICATION' &&
                    msg.turnId === messages.at(-1)?.turnId && (
                      <ClarificationCard
                        question={outcome.clarification}
                        disabled={sending}
                        onAnswer={onSubmitMessage}
                      />
                    )}

                  {!isUser && outcome?.kind === 'COMPLETED' && (
                    <ResultCard
                      queryId={outcome.queryId}
                      sql={outcome.sql}
                      result={outcome.result}
                      assumptions={outcome.assumptions}
                      metrics={outcome.metrics}
                      suggestedChart={outcome.suggestedChart}
                    />
                  )}
                </div>

                {isUser && (
                  <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-secondary text-secondary-foreground">
                    <User className="h-4 w-4" />
                  </div>
                )}
              </article>
            )
          })}

          {sending && (
            <div
              role="status"
              aria-live="polite"
              className="flex items-center gap-2 text-sm text-muted-foreground"
            >
              <span className="h-2 w-2 animate-pulse rounded-full bg-primary" />
              Analyzing intent and executing query…
            </div>
          )}

          {error && (
            <div
              role="alert"
              className="flex items-center justify-between gap-3 rounded-lg border border-destructive/40 bg-destructive/10 px-4 py-2.5 text-sm text-destructive"
            >
              <span>{error}</span>
              <Button
                type="button"
                variant="ghost"
                size="sm"
                onClick={onDismissError}
              >
                Dismiss
              </Button>
            </div>
          )}
        </div>
      </div>

      <div className="border-t border-border bg-card px-4 py-3 sm:px-6">
        <form
          onSubmit={(e) => {
            e.preventDefault()
            submitCurrent()
          }}
          className="mx-auto flex max-w-3xl items-end gap-2"
        >
          <textarea
            aria-label="Ask an analytics question"
            rows={2}
            maxLength={8000}
            disabled={sending}
            placeholder="Ask a question… (Enter to send, Shift+Enter for newline)"
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={handleKeyDown}
            className="min-h-[44px] flex-1 resize-none rounded-lg border border-border bg-background px-3 py-2 text-sm outline-none focus:border-primary focus:ring-1 focus:ring-ring disabled:opacity-60"
          />
          <Button
            type="submit"
            disabled={sending || !input.trim()}
            aria-label="Send message"
            className="gap-1.5"
          >
            <Send className="h-4 w-4" />
            Send
          </Button>
        </form>
      </div>
    </div>
  )
}
