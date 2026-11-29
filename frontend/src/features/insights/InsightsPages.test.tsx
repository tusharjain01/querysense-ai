// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useWorkspaceStore } from '@/features/workspace/workspaceStore'
import { QueryHistoryPage } from './QueryHistoryPage'
import { SchemaExplorerPage } from './SchemaExplorerPage'
import { SettingsPage } from './SettingsPage'

const insightsApiMocks = vi.hoisted(() => ({
  listQueryHistory: vi.fn(),
  getQueryDetail: vi.fn(),
  exportQueryCsv: vi.fn(),
  getApprovedSchema: vi.fn(),
  getBusinessGlossary: vi.fn(),
}))
vi.mock('./insightsApi', () => insightsApiMocks)

vi.mock('@/features/auth/authClient', async () => {
  const actual = await vi.importActual<
    typeof import('@/features/auth/authClient')
  >('@/features/auth/authClient')
  return {
    ...actual,
    logout: vi.fn().mockResolvedValue(undefined),
  }
})

function wrap(ui: React.ReactNode, route = '/history') {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  })
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[route]}>{ui}</MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.resetAllMocks()
  useWorkspaceStore.getState().setTheme('light')
  useWorkspaceStore.getState().setHistoryPageSize(20)
  useWorkspaceStore.getState().setShowSqlByDefault(true)
})
afterEach(cleanup)

describe('QueryHistoryPage', () => {
  it('renders measured query history and opens query details', async () => {
    const user = userEvent.setup()
    insightsApiMocks.listQueryHistory.mockResolvedValue({
      items: [
        {
          id: 'q-1',
          conversationId: 'c-1',
          conversationTitle: 'Q3 Revenue',
          status: 'COMPLETED',
          sql: 'SELECT SUM(total_amount) FROM analytics.orders',
          metrics: {
            executionTimeMs: 42,
            totalProcessingTimeMs: 310,
            llmCalls: 2,
            inputTokens: 400,
            outputTokens: 80,
            totalTokens: 480,
          },
          createdAt: '2026-11-29T08:00:00Z',
        },
      ],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
      hasMore: false,
    })
    insightsApiMocks.getQueryDetail.mockResolvedValue({
      id: 'q-1',
      conversationId: 'c-1',
      status: 'COMPLETED',
      sql: 'SELECT SUM(total_amount) FROM analytics.orders',
      assumptions: ['Filtered to COMPLETED orders'],
      metrics: {
        executionTimeMs: 42,
        totalProcessingTimeMs: 310,
        llmCalls: 2,
        inputTokens: 400,
        outputTokens: 80,
        totalTokens: 480,
      },
      result: {
        columns: [{ name: 'sum', type: 'DECIMAL' }],
        rows: [[12500]],
        rowCount: 1,
        truncated: false,
        executionTimeMs: 42,
      },
      suggestedChart: null,
      createdAt: '2026-11-29T08:00:00Z',
    })

    wrap(<QueryHistoryPage />)

    expect(await screen.findByText('Q3 Revenue')).toBeTruthy()
    expect(screen.getByText('42 ms')).toBeTruthy()
    expect(screen.getByText('480')).toBeTruthy()

    await user.click(screen.getByText('Q3 Revenue'))
    expect(await screen.findByText('Filtered to COMPLETED orders')).toBeTruthy()
    expect(screen.getByText('310 ms')).toBeTruthy()
  })

  it('renders empty and error states', async () => {
    insightsApiMocks.listQueryHistory.mockRejectedValueOnce(
      new Error('Network'),
    )
    wrap(<QueryHistoryPage />)
    expect(await screen.findByRole('alert')).toBeTruthy()
    cleanup()

    insightsApiMocks.listQueryHistory.mockResolvedValueOnce({
      items: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
      hasMore: false,
    })
    wrap(<QueryHistoryPage />)
    expect(await screen.findByText('No queries found')).toBeTruthy()
  })
})

describe('SchemaExplorerPage', () => {
  it('renders approved tables, relationships, and business glossary', async () => {
    const user = userEvent.setup()
    insightsApiMocks.getApprovedSchema.mockResolvedValue({
      version: 'v1',
      businessTimezone: 'Asia/Kolkata',
      tables: [
        {
          name: 'orders',
          schema: 'analytics',
          primaryKey: ['order_id'],
          columns: [
            {
              name: 'total_amount',
              dataType: 'NUMERIC',
              precision: 12,
              scale: 2,
              nullable: false,
            },
          ],
        },
      ],
      relationships: [
        {
          fromTable: 'orders',
          fromColumn: 'customer_id',
          toTable: 'customers',
          toColumn: 'customer_id',
        },
      ],
    })
    insightsApiMocks.getBusinessGlossary.mockResolvedValue({
      version: 'v1',
      businessTimezone: 'Asia/Kolkata',
      metrics: [
        {
          id: 'REVENUE',
          displayName: 'Revenue',
          description: 'sum(x) over analytics.orders.total_amount',
          grain: 'orders',
          calculationRule: 'sum(x)',
          operands: ['analytics.orders.total_amount'],
          requiredFilters: ['analytics.orders.status = COMPLETED'],
          allowedDimensions: ['CITY'],
          synonyms: ['revenue', 'sales'],
        },
      ],
      dimensions: [
        {
          id: 'CITY',
          displayName: 'City',
          description: 'Groups results by analytics.customers.city (FIELD).',
          kind: 'FIELD',
          table: 'customers',
          column: 'city',
          synonyms: ['city'],
        },
      ],
    })

    wrap(<SchemaExplorerPage />, '/schema')

    expect(await screen.findByText('analytics.orders')).toBeTruthy()
    expect(screen.getByText('total_amount')).toBeTruthy()

    await user.click(screen.getByRole('tab', { name: 'Business Glossary' }))
    expect(await screen.findByText('Revenue')).toBeTruthy()
    expect(screen.getByText('City')).toBeTruthy()
  })
})

describe('SettingsPage', () => {
  it('updates theme and query preferences in workspace store', async () => {
    const user = userEvent.setup()
    wrap(<SettingsPage />, '/settings')

    await user.click(screen.getByRole('button', { name: 'Dark' }))
    await waitFor(() => {
      expect(useWorkspaceStore.getState().theme).toBe('dark')
    })

    await user.selectOptions(
      screen.getByLabelText(/Default history page size/i),
      '50',
    )
    expect(useWorkspaceStore.getState().historyPageSize).toBe(50)

    await user.click(screen.getByRole('switch'))
    expect(useWorkspaceStore.getState().showSqlByDefault).toBe(false)
  })
})
