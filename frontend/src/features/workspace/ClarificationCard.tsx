import { useState, type FormEvent } from 'react'
import { HelpCircle, Send } from 'lucide-react'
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
        <HelpCircle className="mt-0.5 h-4 w-4 shrink-0 text-primary" />
        <div className="min-w-0 flex-1 space-y-3">
          <div>
            <p className="text-xs font-medium tracking-wide text-primary uppercase">
              Clarification · {question.field.replaceAll('_', ' ')}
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
                  className="border-primary/40 bg-card hover:bg-primary hover:text-primary-foreground"
                >
                  {option.label}
                </Button>
              ))}
            </div>
          )}

          <form onSubmit={submitFreeText} className="flex items-center gap-2">
            <input
              type="text"
              aria-label="Custom clarification answer"
              placeholder="Or type a custom clarification…"
              value={freeText}
              disabled={disabled}
              maxLength={500}
              onChange={(e) => setFreeText(e.target.value)}
              className="min-w-0 flex-1 rounded-md border border-border bg-background px-3 py-1.5 text-sm outline-none focus:border-primary focus:ring-1 focus:ring-ring disabled:opacity-60"
            />
            <Button
              type="submit"
              size="sm"
              disabled={disabled || !freeText.trim()}
              className="gap-1.5"
            >
              <Send className="h-3.5 w-3.5" />
              Reply
            </Button>
          </form>
        </div>
      </div>
    </section>
  )
}
