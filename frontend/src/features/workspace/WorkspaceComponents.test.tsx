// @vitest-environment jsdom
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ChatPane } from './ChatPane'
import { ClarificationCard } from './ClarificationCard'
import { ResultCard } from './ResultCard'
import type { Message, QueryResult, SendMessageOutcome } from './workspaceTypes'

const workspaceApiMocks = vi.hoisted(() => ({
  downloadQueryCsv: vi.fn(),
  workspaceErrorMessage: vi.fn(() => 'Export failed'),
}))
vi.mock('./workspaceApi', () => workspaceApiMocks)

beforeEach(() => {
  vi.resetAllMocks()
  Object.defineProperty(navigator, 'clipboard', {
    value: { writeText: vi.fn().mockResolvedValue(undefined) },
    configurable: true,
  })
})
afterEach(cleanup)

describe('ClarificationCard', () => {
  const question = {
    field: 'METRIC',
    text: 'Which business metric should I use?',
    options: [
      { id: 'metric:REVENUE', label: 'Revenue' },
      { id: 'metric:UNITS_SOLD', label: 'Units sold' },
    ],
  }

  it('submits stable option IDs and free-text answers', async () => {
    const user = userEvent.setup()
    const onAnswer = vi.fn()
    render(
      <ClarificationCard
        question={question}
        disabled={false}
        onAnswer={onAnswer}
      />,
    )

    await user.click(screen.getByRole('button', { name: 'Revenue' }))
    expect(onAnswer).toHaveBeenCalledWith('metric:REVENUE')

    await user.type(
      screen.getByLabelText('Custom clarification answer'),
      'Gross profit{enter}',
    )
    expect(onAnswer).toHaveBeenCalledWith('Gross profit')
  })

  it('disables options and free-text input while submitting', () => {
    render(
      <ClarificationCard
        question={question}
        disabled={true}
        onAnswer={vi.fn()}
      />,
    )
    expect(screen.getByRole('button', { name: 'Revenue' })).toHaveProperty(
      'disabled',
      true,
    )
    expect(screen.getByLabelText('Custom clarification answer')).toHaveProperty(
      'disabled',
      true,
    )
  })
})

describe('ChatPane', () => {
  it('renders welcome examples, submits on Enter, and allows newline on Shift+Enter', async () => {
    const user = userEvent.setup()
    const onSubmit = vi.fn()
    render(
      <ChatPane
        hasConversation={false}
        messages={[]}
        outcomesByTurn={{}}
        loadingMessages={false}
        sending={false}
        error={null}
        onSubmitMessage={onSubmit}
        onDismissError={vi.fn()}
      />,
    )

    await user.click(screen.getByRole('button', { name: 'Show analytics' }))
    expect(onSubmit).toHaveBeenCalledWith('Show analytics')

    const textarea = screen.getByLabelText('Ask an analytics question')
    await user.type(textarea, '   {Enter}')
    expect(onSubmit).toHaveBeenCalledTimes(1)
    await user.clear(textarea)
    await user.type(textarea, 'Line 1{Shift>}{Enter}{/Shift}Line 2')
    expect(onSubmit).toHaveBeenCalledTimes(1)
    await user.keyboard('{Enter}')
    expect(onSubmit).toHaveBeenCalledWith('Line 1\nLine 2')
  })

  it('shows the submitted text while the server is processing the first turn', () => {
    render(
      <ChatPane
        hasConversation={true}
        messages={[]}
        outcomesByTurn={{}}
        loadingMessages={false}
        sending={true}
        pendingContent="What is our total revenue last month?"
        error={null}
        onSubmitMessage={vi.fn()}
        onDismissError={vi.fn()}
      />,
    )
    expect(
      screen.getByRole('article', { name: 'Pending user message' }).textContent,
    ).toBe('What is our total revenue last month?')
    expect(screen.queryByRole('region', { name: 'Welcome screen' })).toBeNull()
  })

  it('renders user/assistant text safely without HTML injection and shows unsupported/error states', () => {
    const messages: Message[] = [
      {
        id: 'm1',
        turnId: 't1',
        role: 'USER',
        content: '<script>alert(1)</script>',
        responseType: null,
        createdAt: '2026-11-29T00:00:00Z',
      },
      {
        id: 'm2',
        turnId: 't1',
        role: 'ASSISTANT',
        content: 'Unsupported query.',
        responseType: 'UNSUPPORTED_QUERY',
        createdAt: '2026-11-29T00:00:01Z',
      },
    ]
    const outcomes: Record<string, SendMessageOutcome> = {}

    render(
      <ChatPane
        hasConversation={true}
        messages={messages}
        outcomesByTurn={outcomes}
        loadingMessages={false}
        sending={false}
        error="Your session has expired."
        onSubmitMessage={vi.fn()}
        onDismissError={vi.fn()}
      />,
    )

    expect(screen.getByText('<script>alert(1)</script>')).toBeTruthy()
    expect(
      screen.getByText(
        'This question is outside the approved analytics catalog.',
      ),
    ).toBeTruthy()
    expect(screen.getByRole('alert').textContent).toContain(
      'Your session has expired.',
    )
  })
})

describe('ResultCard', () => {
  const result: QueryResult = {
    columns: [
      { name: 'city', type: 'STRING' },
      { name: 'revenue', type: 'DECIMAL' },
    ],
    rows: Array.from({ length: 12 }, (_, idx) => [
      `City ${idx + 1}`,
      `${(idx + 1) * 100}.00`,
    ]),
    rowCount: 12,
    truncated: false,
    executionTimeMs: 14,
  }

  it('renders paginated sortable table, SQL copy, assumptions, metrics, and CSV export', async () => {
    const user = userEvent.setup()
    workspaceApiMocks.downloadQueryCsv.mockResolvedValueOnce(undefined)

    render(
      <ResultCard
        queryId="query-123"
        sql="SELECT analytics.customers.city, sum(analytics.orders.total_amount) AS revenue FROM analytics.orders LIMIT :limit"
        result={result}
        assumptions={['Filtered to COMPLETED orders']}
        metrics={{
          executionTimeMs: 14,
          totalProcessingTimeMs: 180,
          llmCalls: 1,
          inputTokens: 100,
          outputTokens: 40,
          totalTokens: 140,
        }}
        suggestedChart={{ type: 'BAR', xColumn: 'city', yColumn: 'revenue' }}
      />,
    )

    expect(screen.getByText('Page 1 of 2')).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Next' }))
    expect(screen.getByText('Page 2 of 2')).toBeTruthy()
    expect(screen.getByText('City 11')).toBeTruthy()

    await user.click(screen.getByRole('tab', { name: 'SQL' }))
    await user.click(screen.getByRole('button', { name: 'Copy SQL' }))
    expect(screen.getByText('Copied')).toBeTruthy()

    await user.click(screen.getByRole('button', { name: 'Export CSV' }))
    expect(workspaceApiMocks.downloadQueryCsv).toHaveBeenCalledWith('query-123')

    expect(screen.getByText('Filtered to COMPLETED orders')).toBeTruthy()
    expect(screen.getByText('DB: 14 ms')).toBeTruthy()
    expect(screen.getByText('LLM calls: 1')).toBeTruthy()
    expect(screen.getByText('Tokens: 140')).toBeTruthy()
  })
})
