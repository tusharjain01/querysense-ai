import { useState, type FormEvent } from 'react'
import { CircleAlert, Send } from 'kubai-icons-react/line'
import { Button } from '@/components/ui/button'
import type { ClarificationQuestion } from './workspaceTypes'

type Props = {
  question: ClarificationQuestion
  disabled: boolean
  onAnswer: (answer: string) => void
}

export function ClarificationCard({ question, disabled, onAnswer }: Props) {
  const [freeText, setFreeText] = useState('')

  function submitFreeText(event: FormEvent) {
    event.preventDefault()
    const trimmed = freeText.trim()
    if (!trimmed || disabled) return
    onAnswer(trimmed)
    setFreeText('')
  }

  return (
    <section
      aria-label="Clarification required"
      className="mt-3 rounded-lg border border-primary/30 bg-secondary/40 p-4"
    >
      <div className="flex items-start gap-2">
        <CircleAlert
          trigger="parent"
          className="mt-0.5 h-4 w-4 shrink-0 text-primary"
        />
        <div className="min-w-0 flex-1 space-y-3">
          <div>
            <p className="text-xs font-semibold text-primary">
              Clarification ·{' '}
              {question.field.toLowerCase().replaceAll('_', ' ')}
            </p>
            <p className="mt-1 text-sm font-medium text-foreground">
              {question.text}
            </p>
          </div>

          {question.options.length > 0 && (
            <div
              className="flex flex-wrap gap-2"
              role="group"
              aria-label="Clarification options"
            >
              {question.options.map((option) => (
                <Button
                  key={option.id}
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={disabled}
                  onClick={() => onAnswer(option.id)}
                  className="min-h-11 border-primary/40 sm:min-h-8 bg-card hover:bg-primary hover:text-primary-foreground"
                >
                  {option.label}
                </Button>
              ))}
            </div>
          )}

          <form
            onSubmit={submitFreeText}
            className="flex flex-wrap items-center gap-2"
          >
            <input
              type="text"
              aria-label="Custom clarification answer"
              placeholder="Or type a custom clarification…"
              value={freeText}
              disabled={disabled}
              maxLength={500}
              onChange={(e) => setFreeText(e.target.value)}
              className="min-h-11 min-w-24 flex-1 rounded-md border border-border bg-background px-3 py-1.5 text-base outline-none sm:text-sm focus:border-primary focus:ring-1 focus:ring-ring disabled:opacity-60"
            />
            <Button
              type="submit"
              size="sm"
              disabled={disabled || !freeText.trim()}
              className="min-h-11 gap-1.5 sm:min-h-8"
            >
              <Send trigger="parent" className="h-3.5 w-3.5" />
              Reply
            </Button>
          </form>
        </div>
      </div>
    </section>
  )
}
