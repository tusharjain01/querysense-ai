import { useState } from 'react'
import { Dialog } from 'radix-ui'
import { Link } from 'react-router'
import { Button } from '@/components/ui/button'

const completedInSession = new Set<string>()
const steps = [
  {
    title: 'Ask questions in plain English',
    description:
      'Use the workspace to ask questions about synthetic sales and orders. If a request has more than one interpretation, QuerySense asks you to clarify before showing results.',
    example: 'Try asking “What was product revenue by category last month?”',
  },
  {
    title: 'Explore the analytics schema',
    description:
      'The Schema Explorer shows the approved views, their columns and relationships. Use it to see which fields are available for your questions.',
    example:
      'Orders represent purchases. Order items represent individual lines within those purchases.',
    link: { to: '/schema', label: 'Open Schema Explorer' },
  },
  {
    title: 'Look up business definitions',
    description:
      'The Business Glossary explains metrics such as revenue, units sold, and gross profit. It also shows which dimensions each metric can be grouped by.',
    example:
      'Revenue sums completed order totals. Product revenue uses line-item quantities and prices, so you can group it by product or category.',
    link: { to: '/schema?tab=glossary', label: 'Open Business Glossary' },
  },
]

function storageKey(userId: string) {
  return `querysense:onboarding:v1:${userId}`
}

function hasSeenTour(userId: string) {
  if (completedInSession.has(userId)) return true
  try {
    return localStorage.getItem(storageKey(userId)) === 'seen'
  } catch {
    return false
  }
}

export function FirstSignInTour({ userId }: { userId: string }) {
  const [open, setOpen] = useState(() => !hasSeenTour(userId))
  const [index, setIndex] = useState(-1)
  const step = steps[index]

  function dismiss() {
    completedInSession.add(userId)
    try {
      localStorage.setItem(storageKey(userId), 'seen')
    } catch {
      // The in-memory marker still covers navigation during this page session.
    }
    setOpen(false)
  }

  return (
    <Dialog.Root open={open} onOpenChange={(next) => !next && dismiss()}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-50 bg-black/55" />
        <Dialog.Content className="fixed top-1/2 left-1/2 z-50 max-h-[90dvh] w-[calc(100%-2rem)] max-w-lg -translate-x-1/2 -translate-y-1/2 space-y-4 overflow-y-auto rounded-xl border border-border bg-card p-5 text-card-foreground shadow-xl sm:p-7">
          {step && (
            <p className="text-sm text-muted-foreground">
              Step {index + 1} of {steps.length}
            </p>
          )}
          <Dialog.Title aria-live="polite" className="text-xl font-semibold">
            {step ? step.title : 'Welcome to QuerySense AI'}
          </Dialog.Title>
          <Dialog.Description className="text-sm leading-relaxed text-muted-foreground">
            {step
              ? step.description
              : 'Take a quick tour of the analytics workspace, schema explorer, and business glossary.'}
          </Dialog.Description>
          {step && (
            <p className="rounded-lg bg-muted p-3 text-sm">{step.example}</p>
          )}
          {step?.link && (
            <Link
              to={step.link.to}
              onClick={dismiss}
              className="inline-block text-sm font-medium text-primary underline underline-offset-4"
            >
              {step.link.label}
            </Link>
          )}
          <div className="flex flex-wrap justify-end gap-2">
            <Button variant="ghost" onClick={dismiss}>
              Skip tour
            </Button>
            {index > 0 && (
              <Button variant="outline" onClick={() => setIndex(index - 1)}>
                Back
              </Button>
            )}
            <Button
              onClick={() =>
                index === steps.length - 1 ? dismiss() : setIndex(index + 1)
              }
            >
              {index < 0
                ? 'Take the tour'
                : index === steps.length - 1
                  ? 'Finish tour'
                  : 'Next'}
            </Button>
          </div>
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  )
}
