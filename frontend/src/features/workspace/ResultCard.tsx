import { useMemo, useState } from 'react'
import {
  flexRender,
  getCoreRowModel,
  getPaginationRowModel,
  getSortedRowModel,
  useReactTable,
  type ColumnDef,
  type SortingState,
} from '@tanstack/react-table'
import {
  ArrowUpDown,
  BarChart3,
  Check,
  Code2,
  Copy,
  Download,
  Info,
  Table as TableIcon,
} from 'lucide-react'
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { Button } from '@/components/ui/button'
import { downloadQueryCsv, workspaceErrorMessage } from './workspaceApi'
import type {
  CellValue,
  ChartSuggestion,
  QueryMetrics,
  QueryResult,
} from './workspaceTypes'

type Props = {
  queryId: string
  sql: string
  result: QueryResult
  assumptions: string[]
  metrics: QueryMetrics | null
  suggestedChart: ChartSuggestion | null
}

type Tab = 'table' | 'chart' | 'sql'

const CHART_COLORS = [
  '#4f46e5',
  '#6366f1',
  '#818cf8',
  '#0ea5e9',
  '#14b8a6',
  '#f59e0b',
]

const SQL_KEYWORDS = new Set([
  'SELECT',
  'FROM',
  'WHERE',
  'JOIN',
  'INNER',
  'LEFT',
  'ON',
  'AND',
  'OR',
  'AS',
  'GROUP',
  'BY',
  'ORDER',
  'ASC',
  'DESC',
  'LIMIT',
  'HAVING',
  'DISTINCT',
  'CASE',
  'WHEN',
  'THEN',
  'ELSE',
  'END',
  'IN',
  'IS',
  'NULL',
  'NOT',
  'AT',
  'TIME',
  'ZONE',
])

function SqlCodeBlock({ sql }: { sql: string }) {
  const tokens = sql.split(/(\s+|[,()])/)
  return (
    <pre className="overflow-x-auto rounded-md bg-slate-950 p-3 text-xs leading-relaxed text-slate-100">
      <code>
        {tokens.map((token, idx) => {
          const upper = token.toUpperCase()
          if (SQL_KEYWORDS.has(upper)) {
            return (
              <span key={idx} className="font-semibold text-indigo-400">
                {token}
              </span>
            )
          }
          if (token.startsWith(':')) {
            return (
              <span key={idx} className="font-medium text-emerald-400">
                {token}
              </span>
            )
          }
          if (token.startsWith('analytics.')) {
            return (
              <span key={idx} className="text-sky-300">
                {token}
              </span>
            )
          }
          return <span key={idx}>{token}</span>
        })}
      </code>
    </pre>
  )
}

export function ResultCard({
  queryId,
  sql,
  result,
  assumptions,
  metrics,
  suggestedChart,
}: Props) {
  const [tab, setTab] = useState<Tab>('table')
  const [sorting, setSorting] = useState<SortingState>([])
  const [copied, setCopied] = useState(false)
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)

  const columns = useMemo<ColumnDef<Record<string, CellValue>>[]>(
    () =>
      result.columns.map((col, colIndex) => ({
        id: col.name + '_' + colIndex,
        accessorFn: (row) => row[col.name],
        header: col.name,
        cell: (info) => {
          const val = info.getValue()
          return val === null || val === undefined ? (
            <span className="text-muted-foreground italic">null</span>
          ) : (
            String(val)
          )
        },
      })),
    [result.columns],
  )

  const tableData = useMemo(
    () =>
      result.rows.map((row) => {
        const record: Record<string, CellValue> = {}
        result.columns.forEach((col, idx) => {
          record[col.name] = row[idx] ?? null
        })
        return record
      }),
    [result.columns, result.rows],
  )

  const table = useReactTable({
    data: tableData,
    columns,
    state: { sorting },
    onSortingChange: setSorting,
    getCoreRowModel: getCoreRowModel(),
    getSortedRowModel: getSortedRowModel(),
    getPaginationRowModel: getPaginationRowModel(),
    initialState: { pagination: { pageSize: 10 } },
  })

  const chartData = useMemo(() => {
    if (!suggestedChart) return []
    const xIdx = result.columns.findIndex(
      (c) => c.name === suggestedChart.xColumn,
    )
    const yIdx = result.columns.findIndex(
      (c) => c.name === suggestedChart.yColumn,
    )
    if (xIdx < 0 || yIdx < 0) return []
    return result.rows.map((row) => ({
      x: row[xIdx] === null ? 'null' : String(row[xIdx]),
      y: Number(row[yIdx] ?? 0),
    }))
  }, [result.columns, result.rows, suggestedChart])

  async function copySql() {
    try {
      await navigator.clipboard.writeText(sql)
      setCopied(true)
      setTimeout(() => setCopied(false), 1800)
    } catch {
      setCopied(false)
    }
  }

  async function handleExport() {
    setExporting(true)
    setExportError(null)
    try {
      await downloadQueryCsv(queryId)
    } catch (error: unknown) {
      setExportError(workspaceErrorMessage(error))
    } finally {
      setExporting(false)
    }
  }

  return (
    <section
      aria-label="Query results"
      className="mt-3 rounded-lg border border-border bg-card text-card-foreground shadow-xs"
    >
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-3 py-2">
        <div
          role="tablist"
          aria-label="Result views"
          className="flex items-center gap-1"
        >
          <Button
            type="button"
            role="tab"
            aria-selected={tab === 'table'}
            variant={tab === 'table' ? 'secondary' : 'ghost'}
            size="sm"
            onClick={() => setTab('table')}
            className="gap-1.5 text-xs"
          >
            <TableIcon className="h-3.5 w-3.5" />
            Table ({result.rowCount})
          </Button>
          {suggestedChart && chartData.length > 0 && (
            <Button
              type="button"
              role="tab"
              aria-selected={tab === 'chart'}
              variant={tab === 'chart' ? 'secondary' : 'ghost'}
              size="sm"
              onClick={() => setTab('chart')}
              className="gap-1.5 text-xs"
            >
              <BarChart3 className="h-3.5 w-3.5" />
              Chart
            </Button>
          )}
          <Button
            type="button"
            role="tab"
            aria-selected={tab === 'sql'}
            variant={tab === 'sql' ? 'secondary' : 'ghost'}
            size="sm"
            onClick={() => setTab('sql')}
            className="gap-1.5 text-xs"
          >
            <Code2 className="h-3.5 w-3.5" />
            SQL
          </Button>
        </div>

        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={exporting}
          onClick={() => void handleExport()}
          className="gap-1.5 text-xs"
        >
          <Download className="h-3.5 w-3.5" />
          {exporting ? 'Exporting…' : 'Export CSV'}
        </Button>
      </div>

      {exportError && (
        <p role="alert" className="px-3 pt-2 text-xs text-destructive">
          {exportError}
        </p>
      )}

      <div className="p-3">
        {tab === 'table' && (
          <div className="space-y-2">
            {result.rows.length === 0 ? (
              <p className="py-6 text-center text-sm text-muted-foreground">
                Query returned 0 rows.
              </p>
            ) : (
              <>
                <div className="overflow-x-auto rounded-md border border-border">
                  <table className="w-full border-collapse text-left text-xs">
                    <thead className="bg-muted/70">
                      {table.getHeaderGroups().map((headerGroup) => (
                        <tr key={headerGroup.id}>
                          {headerGroup.headers.map((header) => (
                            <th
                              key={header.id}
                              className="border-b border-border px-3 py-2 font-semibold text-foreground"
                            >
                              <button
                                type="button"
                                onClick={header.column.getToggleSortingHandler()}
                                className="inline-flex items-center gap-1 hover:text-primary"
                              >
                                {flexRender(
                                  header.column.columnDef.header,
                                  header.getContext(),
                                )}
                                <ArrowUpDown className="h-3 w-3 text-muted-foreground" />
                              </button>
                            </th>
                          ))}
                        </tr>
                      ))}
                    </thead>
                    <tbody>
                      {table.getRowModel().rows.map((row) => (
                        <tr
                          key={row.id}
                          className="border-b border-border/60 last:border-b-0 hover:bg-muted/40"
                        >
                          {row.getVisibleCells().map((cell) => (
                            <td
                              key={cell.id}
                              className="px-3 py-2 whitespace-nowrap text-foreground"
                            >
                              {flexRender(
                                cell.column.columnDef.cell,
                                cell.getContext(),
                              )}
                            </td>
                          ))}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>

                {table.getPageCount() > 1 && (
                  <div className="flex items-center justify-between text-xs text-muted-foreground">
                    <span>
                      Page {table.getState().pagination.pageIndex + 1} of{' '}
                      {table.getPageCount()}
                    </span>
                    <div className="flex gap-1">
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        disabled={!table.getCanPreviousPage()}
                        onClick={() => table.previousPage()}
                      >
                        Previous
                      </Button>
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        disabled={!table.getCanNextPage()}
                        onClick={() => table.nextPage()}
                      >
                        Next
                      </Button>
                    </div>
                  </div>
                )}
              </>
            )}
            {result.truncated && (
              <p className="text-xs text-amber-600 dark:text-amber-400">
                Results were truncated to the configured row cap.
              </p>
            )}
          </div>
        )}

        {tab === 'chart' && suggestedChart && chartData.length > 0 && (
          <div className="h-72 w-full" aria-label="Query chart visualization">
            <ResponsiveContainer width="100%" height="100%">
              {suggestedChart.type === 'LINE' ? (
                <LineChart data={chartData}>
                  <CartesianGrid strokeDasharray="3 3" opacity={0.25} />
                  <XAxis dataKey="x" tick={{ fontSize: 11 }} />
                  <YAxis tick={{ fontSize: 11 }} />
                  <Tooltip />
                  <Line
                    type="monotone"
                    dataKey="y"
                    name={suggestedChart.yColumn}
                    stroke="#4f46e5"
                    strokeWidth={2}
                  />
                </LineChart>
              ) : suggestedChart.type === 'PIE' ? (
                <PieChart>
                  <Tooltip />
                  <Pie
                    data={chartData}
                    dataKey="y"
                    nameKey="x"
                    cx="50%"
                    cy="50%"
                    outerRadius={95}
                    label
                  >
                    {chartData.map((_entry, idx) => (
                      <Cell
                        key={idx}
                        fill={CHART_COLORS[idx % CHART_COLORS.length]}
                      />
                    ))}
                  </Pie>
                </PieChart>
              ) : (
                <BarChart data={chartData}>
                  <CartesianGrid strokeDasharray="3 3" opacity={0.25} />
                  <XAxis dataKey="x" tick={{ fontSize: 11 }} />
                  <YAxis tick={{ fontSize: 11 }} />
                  <Tooltip />
                  <Bar
                    dataKey="y"
                    name={suggestedChart.yColumn}
                    fill="#4f46e5"
                    radius={[4, 4, 0, 0]}
                  />
                </BarChart>
              )}
            </ResponsiveContainer>
          </div>
        )}

        {tab === 'sql' && (
          <div className="space-y-2">
            <div className="flex items-center justify-between">
              <span className="text-xs text-muted-foreground">
                Validated read-only PostgreSQL query
              </span>
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() => void copySql()}
                className="gap-1.5 text-xs"
              >
                {copied ? (
                  <>
                    <Check className="h-3.5 w-3.5 text-emerald-500" />
                    Copied
                  </>
                ) : (
                  <>
                    <Copy className="h-3.5 w-3.5" />
                    Copy SQL
                  </>
                )}
              </Button>
            </div>
            <SqlCodeBlock sql={sql} />
          </div>
        )}
      </div>

      {(assumptions.length > 0 || metrics) && (
        <div className="space-y-1.5 border-t border-border bg-muted/40 px-3 py-2 text-xs text-muted-foreground">
          {assumptions.length > 0 && (
            <div className="flex flex-wrap items-center gap-1.5">
              <Info className="h-3.5 w-3.5 shrink-0 text-primary" />
              <span>Assumptions:</span>
              {assumptions.map((item, idx) => (
                <span
                  key={idx}
                  className="rounded bg-secondary px-1.5 py-0.5 text-[11px] text-secondary-foreground"
                >
                  {item}
                </span>
              ))}
            </div>
          )}
          {metrics && (
            <div className="flex flex-wrap gap-x-4 gap-y-1 text-[11px]">
              <span>DB: {metrics.executionTimeMs} ms</span>
              <span>Total: {metrics.totalProcessingTimeMs} ms</span>
              <span>LLM calls: {metrics.llmCalls}</span>
              {metrics.totalTokens !== null && (
                <span>Tokens: {metrics.totalTokens}</span>
              )}
            </div>
          )}
        </div>
      )}
    </section>
  )
}
