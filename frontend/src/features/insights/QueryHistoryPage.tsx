import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Download, Search, X } from 'kubai-icons-react/line'
import { Button } from '@/components/ui/button'
import { workspaceErrorMessage } from '@/features/workspace/workspaceApi'
import { useWorkspaceStore } from '@/features/workspace/workspaceStore'
import { AppNavHeader } from './AppNavHeader'
import { exportQueryCsv, getQueryDetail, listQueryHistory } from './insightsApi'
import type { QueryHistoryStatus } from './insightsTypes'

const STATUS_OPTIONS: { value: QueryHistoryStatus | ''; label: string }[] = [
  { value: '', label: 'All statuses' },
  { value: 'COMPLETED', label: 'Completed' },
  { value: 'NEEDS_CLARIFICATION', label: 'Needs clarification' },
  { value: 'UNSUPPORTED_QUERY', label: 'Unsupported' },
  { value: 'FAILED', label: 'Failed' },
]

function formatMs(value: number | null | undefined): string {
  return typeof value === 'number' ? `${value} ms` : '—'
}

function formatNumber(value: number | null | undefined): string {
  return typeof value === 'number' ? String(value) : '—'
}

function formatDateTime(iso: string): string {
  const date = new Date(iso)
  return Number.isNaN(date.getTime()) ? iso : date.toLocaleString()
}

export function QueryHistoryPage() {
  const historyPageSize = useWorkspaceStore((s) => s.historyPageSize)
  const showSqlByDefault = useWorkspaceStore((s) => s.showSqlByDefault)

  const [searchInput, setSearchInput] = useState('')
  const [appliedSearch, setAppliedSearch] = useState('')
  const [status, setStatus] = useState<QueryHistoryStatus | ''>('')
  const [fromDate, setFromDate] = useState('')
  const [toDate, setToDate] = useState('')
  const [page, setPage] = useState(0)
  const [selectedQueryId, setSelectedQueryId] = useState<string | null>(null)
  const [exportError, setExportError] = useState<string | null>(null)

  const historyQuery = useQuery({
    queryKey: [
      'query-history',
      page,
      historyPageSize,
      appliedSearch,
      status,
      fromDate,
      toDate,
    ],
    queryFn: () =>
      listQueryHistory({
        page,
        size: historyPageSize,
        search: appliedSearch,
        status,
        from: fromDate || undefined,
        to: toDate || undefined,
      }),
  })

  const detailQuery = useQuery({
    queryKey: ['query-detail', selectedQueryId],
    queryFn: () => getQueryDetail(selectedQueryId!),
    enabled: Boolean(selectedQueryId),
  })

  function handleSearchSubmit(e: React.FormEvent) {
    e.preventDefault()
    setPage(0)
    setAppliedSearch(searchInput.trim())
  }

  function handleResetFilters() {
    setSearchInput('')
    setAppliedSearch('')
    setStatus('')
    setFromDate('')
    setToDate('')
    setPage(0)
  }

  async function handleExportCsv(queryId: string) {
    setExportError(null)
    try {
      const csv = await exportQueryCsv(queryId)
      const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' })
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = `query-${queryId}.csv`
      document.body.appendChild(link)
      link.click()
      document.body.removeChild(link)
      URL.revokeObjectURL(url)
    } catch (err) {
      setExportError(workspaceErrorMessage(err))
    }
  }

  const items = historyQuery.data?.items ?? []
  const totalElements = historyQuery.data?.totalElements ?? 0
  const totalPages = historyQuery.data?.totalPages ?? 0
  const hasMore = historyQuery.data?.hasMore ?? false

  return (
    <div className="min-h-screen bg-background text-foreground">
      <AppNavHeader title="Query History" />
      <main className="mx-auto max-w-6xl space-y-6 px-4 py-6">
        <div>
          <h1 className="text-2xl font-semibold">Query History</h1>
          <p className="mt-1 text-sm text-muted-foreground">
            Browse your persisted analytics queries, inspect measured execution
            metadata, and export results.
          </p>
        </div>

        <section
          aria-label="Query history filters"
          className="rounded-lg border border-border bg-card p-4"
        >
          <form
            onSubmit={handleSearchSubmit}
            className="grid gap-3 md:grid-cols-[2fr_1fr_1fr_1fr_auto]"
          >
            <div>
              <label
                htmlFor="history-search"
                className="mb-1 block text-xs font-medium text-muted-foreground"
              >
                Search title or SQL
              </label>
              <div className="relative">
                <Search
                  className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-muted-foreground"
                  aria-hidden="true"
                />
                <input
                  id="history-search"
                  type="search"
                  value={searchInput}
                  onChange={(e) => setSearchInput(e.target.value)}
                  placeholder="Search conversation title, SQL, or metric..."
                  className="w-full rounded-md border border-input bg-background py-1.5 pl-8 pr-3 text-sm"
                />
              </div>
            </div>

            <div>
              <label
                htmlFor="history-status"
                className="mb-1 block text-xs font-medium text-muted-foreground"
              >
                Status
              </label>
              <select
                id="history-status"
                value={status}
                onChange={(e) => {
                  setStatus(e.target.value as QueryHistoryStatus | '')
                  setPage(0)
                }}
                className="w-full rounded-md border border-input bg-background px-3 py-1.5 text-sm"
              >
                {STATUS_OPTIONS.map((opt) => (
                  <option key={opt.label} value={opt.value}>
                    {opt.label}
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label
                htmlFor="history-from"
                className="mb-1 block text-xs font-medium text-muted-foreground"
              >
                From date
              </label>
              <input
                id="history-from"
                type="date"
                value={fromDate}
                onChange={(e) => {
                  setFromDate(e.target.value)
                  setPage(0)
                }}
                className="w-full rounded-md border border-input bg-background px-3 py-1.5 text-sm"
              />
            </div>

            <div>
              <label
                htmlFor="history-to"
                className="mb-1 block text-xs font-medium text-muted-foreground"
              >
                To date
              </label>
              <input
                id="history-to"
                type="date"
                value={toDate}
                onChange={(e) => {
                  setToDate(e.target.value)
                  setPage(0)
                }}
                className="w-full rounded-md border border-input bg-background px-3 py-1.5 text-sm"
              />
            </div>

            <div className="flex items-end gap-2">
              <Button type="submit" size="sm">
                Apply
              </Button>
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={handleResetFilters}
              >
                Reset
              </Button>
            </div>
          </form>
        </section>

        {historyQuery.isError && (
          <div
            role="alert"
            className="flex items-center justify-between rounded-lg border border-destructive/40 bg-destructive/10 px-4 py-3 text-sm text-destructive"
          >
            <span>{workspaceErrorMessage(historyQuery.error)}</span>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => void historyQuery.refetch()}
            >
              Retry
            </Button>
          </div>
        )}

        <div className="grid grid-cols-1 gap-6 lg:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
          <section
            aria-label="Query history results"
            className="min-w-0 rounded-lg border border-border bg-card"
          >
            {historyQuery.isLoading ? (
              <div className="p-6 text-sm text-muted-foreground">
                Loading query history...
              </div>
            ) : items.length === 0 ? (
              <div className="p-8 text-center">
                <p className="text-sm font-medium">No queries found</p>
                <p className="mt-1 text-xs text-muted-foreground">
                  Try adjusting your search or filters, or run a query in the
                  workspace.
                </p>
              </div>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-sm">
                  <thead className="border-b border-border bg-muted/50 text-xs text-muted-foreground">
                    <tr>
                      <th className="px-4 py-2.5 font-medium">Conversation</th>
                      <th className="px-4 py-2.5 font-medium">Status</th>
                      <th className="px-4 py-2.5 font-medium">DB Time</th>
                      <th className="px-4 py-2.5 font-medium">Tokens</th>
                      <th className="px-4 py-2.5 font-medium">Created</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-border">
                    {items.map((item) => {
                      const selected = item.id === selectedQueryId
                      return (
                        <tr
                          key={item.id}
                          className={`cursor-pointer transition-colors hover:bg-muted/40 ${
                            selected ? 'bg-muted/60' : ''
                          }`}
                        >
                          <td className="px-4 py-3">
                            <button
                              data-kubai-trigger=""
                              type="button"
                              onClick={() => setSelectedQueryId(item.id)}
                              className="text-left font-medium text-foreground hover:underline"
                            >
                              {item.conversationTitle}
                            </button>
                            {item.sql && (
                              <p className="mt-0.5 max-w-xs truncate font-mono text-[11px] text-muted-foreground">
                                {item.sql}
                              </p>
                            )}
                          </td>
                          <td className="px-4 py-3 text-xs font-medium">
                            {item.status}
                          </td>
                          <td className="px-4 py-3 text-xs text-muted-foreground">
                            {formatMs(item.metrics?.executionTimeMs)}
                          </td>
                          <td className="px-4 py-3 text-xs text-muted-foreground">
                            {formatNumber(item.metrics?.totalTokens)}
                          </td>
                          <td className="px-4 py-3 text-xs text-muted-foreground">
                            {formatDateTime(item.createdAt)}
                          </td>
                        </tr>
                      )
                    })}
                  </tbody>
                </table>
              </div>
            )}

            <div className="flex items-center justify-between border-t border-border px-4 py-3 text-xs text-muted-foreground">
              <span>
                Page {totalPages === 0 ? 0 : page + 1} of {totalPages} (
                {totalElements} total)
              </span>
              <div className="flex gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={page === 0 || historyQuery.isLoading}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Previous
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={!hasMore || historyQuery.isLoading}
                  onClick={() => setPage((p) => p + 1)}
                >
                  Next
                </Button>
              </div>
            </div>
          </section>

          <aside
            aria-label="Query detail"
            className="rounded-lg border border-border bg-card p-4"
          >
            {!selectedQueryId ? (
              <p className="text-sm text-muted-foreground">
                Select a query from the table to inspect its SQL, assumptions,
                measured metrics, and result snapshot.
              </p>
            ) : detailQuery.isLoading ? (
              <p className="text-sm text-muted-foreground">
                Loading query details...
              </p>
            ) : detailQuery.isError ? (
              <p role="alert" className="text-sm text-destructive">
                {workspaceErrorMessage(detailQuery.error)}
              </p>
            ) : detailQuery.data ? (
              <div className="space-y-4">
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <h2 className="text-base font-semibold">Query Details</h2>
                    <p className="text-xs text-muted-foreground">
                      Status: {detailQuery.data.status} ·{' '}
                      {formatDateTime(detailQuery.data.createdAt)}
                    </p>
                  </div>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon"
                    aria-label="Close query detail"
                    onClick={() => setSelectedQueryId(null)}
                  >
                    <X trigger="parent" className="h-4 w-4" />
                  </Button>
                </div>

                {detailQuery.data.metrics && (
                  <dl className="grid grid-cols-2 gap-2 rounded-md border border-border bg-muted/30 p-3 text-xs">
                    <div>
                      <dt className="text-muted-foreground">DB execution</dt>
                      <dd className="font-medium">
                        {formatMs(detailQuery.data.metrics.executionTimeMs)}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-muted-foreground">
                        Total processing
                      </dt>
                      <dd className="font-medium">
                        {formatMs(
                          detailQuery.data.metrics.totalProcessingTimeMs,
                        )}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-muted-foreground">LLM calls</dt>
                      <dd className="font-medium">
                        {formatNumber(detailQuery.data.metrics.llmCalls)}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-muted-foreground">Total tokens</dt>
                      <dd className="font-medium">
                        {formatNumber(detailQuery.data.metrics.totalTokens)}
                      </dd>
                    </div>
                  </dl>
                )}

                {detailQuery.data.sql && (
                  <details open={showSqlByDefault}>
                    <summary className="cursor-pointer text-xs font-medium text-foreground">
                      Generated SQL
                    </summary>
                    <pre className="mt-2 overflow-x-auto rounded-md bg-muted p-3 font-mono text-xs">
                      {detailQuery.data.sql}
                    </pre>
                  </details>
                )}

                {detailQuery.data.assumptions.length > 0 && (
                  <div>
                    <h3 className="text-xs font-medium text-foreground">
                      Assumptions
                    </h3>
                    <ul className="mt-1 list-disc space-y-1 pl-4 text-xs text-muted-foreground">
                      {detailQuery.data.assumptions.map((item) => (
                        <li key={item}>{item}</li>
                      ))}
                    </ul>
                  </div>
                )}

                {detailQuery.data.result && (
                  <div className="space-y-2">
                    <div className="flex items-center justify-between">
                      <span className="text-xs text-muted-foreground">
                        {detailQuery.data.result.rowCount} row(s)
                        {detailQuery.data.result.truncated
                          ? ' (truncated)'
                          : ''}
                      </span>
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        onClick={() =>
                          void handleExportCsv(detailQuery.data.id)
                        }
                      >
                        <Download
                          trigger="parent"
                          className="mr-1.5 h-3.5 w-3.5"
                        />
                        Export CSV
                      </Button>
                    </div>
                    {exportError && (
                      <p role="alert" className="text-xs text-destructive">
                        {exportError}
                      </p>
                    )}
                    {detailQuery.data.result.rows.length > 0 && (
                      <div className="max-h-56 overflow-auto rounded border border-border">
                        <table className="w-full text-left text-xs">
                          <thead className="border-b border-border bg-muted/50">
                            <tr>
                              {detailQuery.data.result.columns.map((col) => (
                                <th
                                  key={col.name}
                                  className="px-2 py-1.5 font-medium"
                                >
                                  {col.name}
                                </th>
                              ))}
                            </tr>
                          </thead>
                          <tbody className="divide-y divide-border">
                            {detailQuery.data.result.rows
                              .slice(0, 20)
                              .map((row, idx) => (
                                <tr key={idx}>
                                  {row.map((cell, cIdx) => (
                                    <td key={cIdx} className="px-2 py-1">
                                      {cell === null ? 'null' : String(cell)}
                                    </td>
                                  ))}
                                </tr>
                              ))}
                          </tbody>
                        </table>
                      </div>
                    )}
                  </div>
                )}
              </div>
            ) : null}
          </aside>
        </div>
      </main>
    </div>
  )
}
