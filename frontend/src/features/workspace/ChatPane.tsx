import { useState, type KeyboardEvent } from 'react'
import {
  TriangleAlert,
  Bot,
  Send,
  Database,
  User,
} from 'kubai-icons-react/line'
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
  pendingContent?: string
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
  pendingContent,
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
    if (
      event.key === 'Enter' &&
      !event.shiftKey &&
      !event.nativeEvent.isComposing
    ) {
      event.preventDefault()
      submitCurrent()
    }
  }

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="flex-1 overflow-y-auto overscroll-contain px-3 py-4 sm:px-6 sm:py-6">
        <div className="mx-auto max-w-3xl space-y-5">
          {loadingMessages && (
            <p
              className="text-center text-sm text-muted-foreground"
              role="status"
            >
              Loading conversation history…
            </p>
          )}

          {!loadingMessages &&
            !pendingContent &&
            (!hasConversation || messages.length === 0) && (
              <section
                aria-label="Welcome screen"
                className="border-y border-border py-6"
              >
                <div className="flex h-11 w-11 items-center text-primary">
                  <Database trigger="parent" className="h-5 w-5" />
                </div>
                <h1 className="mt-3 text-xl font-semibold text-foreground">
                  Ask a business question
                </h1>
                <p className="mt-1 text-sm text-muted-foreground">
                  Ask about orders, sales, or customers. If a metric or date is
                  unclear, QuerySense asks before running SQL.
                </p>
                <div className="mt-5 divide-y divide-border border-y border-border">
                  {EXAMPLE_QUESTIONS.map((example) => (
                    <button
                      data-kubai-trigger=""
                      key={example}
                      type="button"
                      disabled={sending}
                      onClick={() => onSubmitMessage(example)}
                      className="block min-h-11 w-full px-2 py-2 text-left text-sm font-medium text-foreground transition-colors hover:bg-muted disabled:opacity-50"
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
                className={`flex gap-2 sm:gap-3 ${isUser ? 'justify-end' : 'justify-start'}`}
              >
                {!isUser && (
                  <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-primary text-primary-foreground">
                    <Bot trigger="parent" className="h-4 w-4" />
                  </div>
                )}

                <div
                  className={`min-w-0 max-w-2xl rounded-xl px-2.5 py-3 sm:px-4 text-sm ${
                    isUser
                      ? 'bg-primary text-primary-foreground'
                      : 'w-full border border-border bg-card text-card-foreground'
                  }`}
                >
                  <p className="whitespace-pre-wrap [overflow-wrap:anywhere]">
                    {msg.content}
                  </p>

                  {!isUser && msg.responseType === 'UNSUPPORTED_QUERY' && (
                    <div
                      role="status"
                      className="mt-2 flex items-center gap-2 rounded-md bg-secondary px-3 py-2 text-xs text-secondary-foreground"
                    >
                      <TriangleAlert
                        trigger="parent"
                        className="h-4 w-4 shrink-0"
                      />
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
                    <User trigger="parent" className="h-4 w-4" />
                  </div>
                )}
              </article>
            )
          })}

          {pendingContent && (
            <article
              aria-label="Pending user message"
              className="flex justify-end"
            >
              <p className="min-w-0 max-w-2xl rounded-xl bg-primary px-2.5 py-3 text-sm whitespace-pre-wrap text-primary-foreground [overflow-wrap:anywhere] sm:px-4">
                {pendingContent}
              </p>
            </article>
          )}

          {sending && (
            <div
              role="status"
              aria-live="polite"
              className="flex items-center gap-2 text-sm text-muted-foreground"
            >
              <span className="h-2 w-2 rounded-full bg-primary" />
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

      <div className="shrink-0 border-t border-border bg-card px-3 pt-3 pb-[max(0.75rem,env(safe-area-inset-bottom))] sm:px-6">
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
            className="min-h-11 min-w-0 flex-1 resize-none rounded-lg border border-border bg-background px-3 py-2 text-base outline-none sm:text-sm focus:border-primary focus:ring-1 focus:ring-ring disabled:opacity-60"
          />
          <Button
            type="submit"
            disabled={sending || !input.trim()}
            aria-label="Send message"
            className="min-h-11 shrink-0 gap-1.5"
          >
            <Send trigger="parent" className="h-4 w-4" />
            Send
          </Button>
        </form>
      </div>
    </div>
  )
}
