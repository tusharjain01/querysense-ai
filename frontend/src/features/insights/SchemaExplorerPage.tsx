import { useMemo, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Search } from 'kubai-icons-react/line'
import { useSearchParams } from 'react-router'
import { Button } from '@/components/ui/button'
import { workspaceErrorMessage } from '@/features/workspace/workspaceApi'
import { AppNavHeader } from './AppNavHeader'
import { getApprovedSchema, getBusinessGlossary } from './insightsApi'

type Tab = 'tables' | 'glossary'

export function SchemaExplorerPage() {
  const [searchParams, setSearchParams] = useSearchParams()
  const tab: Tab =
    searchParams.get('tab') === 'glossary' ? 'glossary' : 'tables'

  function setTab(next: Tab) {
    setSearchParams(
      (current) => {
        const params = new URLSearchParams(current)
        if (next === 'glossary') params.set('tab', next)
        else params.delete('tab')
        return params
      },
      { replace: true },
    )
  }
  const [filter, setFilter] = useState('')

  const schemaQuery = useQuery({
    queryKey: ['approved-schema'],
    queryFn: getApprovedSchema,
  })

  const glossaryQuery = useQuery({
    queryKey: ['business-glossary'],
    queryFn: getBusinessGlossary,
  })

  const normalizedFilter = filter.trim().toLowerCase()

  const filteredTables = useMemo(() => {
    const tables = schemaQuery.data?.tables ?? []
    if (!normalizedFilter) return tables
    return tables.filter(
      (table) =>
        table.name.toLowerCase().includes(normalizedFilter) ||
        table.columns.some((col) =>
          col.name.toLowerCase().includes(normalizedFilter),
        ),
    )
  }, [schemaQuery.data, normalizedFilter])

  const filteredMetrics = useMemo(() => {
    const metrics = glossaryQuery.data?.metrics ?? []
    if (!normalizedFilter) return metrics
    return metrics.filter(
      (metric) =>
        metric.id.toLowerCase().includes(normalizedFilter) ||
        metric.displayName.toLowerCase().includes(normalizedFilter) ||
        metric.description.toLowerCase().includes(normalizedFilter) ||
        metric.synonyms.some((syn) =>
          syn.toLowerCase().includes(normalizedFilter),
        ),
    )
  }, [glossaryQuery.data, normalizedFilter])

  const filteredDimensions = useMemo(() => {
    const dimensions = glossaryQuery.data?.dimensions ?? []
    if (!normalizedFilter) return dimensions
    return dimensions.filter(
      (dim) =>
        dim.id.toLowerCase().includes(normalizedFilter) ||
        dim.displayName.toLowerCase().includes(normalizedFilter) ||
        dim.table.toLowerCase().includes(normalizedFilter) ||
        dim.column.toLowerCase().includes(normalizedFilter) ||
        dim.synonyms.some((syn) =>
          syn.toLowerCase().includes(normalizedFilter),
        ),
    )
  }, [glossaryQuery.data, normalizedFilter])

  const isLoading = schemaQuery.isLoading || glossaryQuery.isLoading
  const error = schemaQuery.error ?? glossaryQuery.error

  return (
    <div className="min-h-screen bg-background text-foreground">
      <AppNavHeader title="Schema Explorer" />
      <main className="mx-auto max-w-6xl space-y-6 px-4 py-6">
        <div className="flex flex-wrap items-end justify-between gap-4">
          <div>
            <h1 className="text-2xl font-semibold">
              Approved Schema & Business Glossary
            </h1>
            <p className="mt-1 text-sm text-muted-foreground">
              Read-only catalog of approved analytics views, relationships, and
              governed metric definitions.
              {schemaQuery.data && (
                <span className="ml-2 text-xs">
                  (Catalog {schemaQuery.data.version} ·{' '}
                  {schemaQuery.data.businessTimezone})
                </span>
              )}
            </p>
          </div>

          <div
            className="flex flex-wrap gap-2"
            role="tablist"
            aria-label="Schema views"
          >
            <Button
              type="button"
              role="tab"
              aria-selected={tab === 'tables'}
              variant={tab === 'tables' ? 'default' : 'outline'}
              size="sm"
              onClick={() => setTab('tables')}
            >
              Tables & Relationships
            </Button>
            <Button
              type="button"
              role="tab"
              aria-selected={tab === 'glossary'}
              variant={tab === 'glossary' ? 'default' : 'outline'}
              size="sm"
              onClick={() => setTab('glossary')}
            >
              Business Glossary
            </Button>
          </div>
        </div>

        <div className="relative max-w-md">
          <Search
            className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-muted-foreground"
            aria-hidden="true"
          />
          <input
            type="search"
            aria-label="Filter schema and glossary"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            placeholder="Filter tables, columns, metrics, or synonyms..."
            className="w-full rounded-md border border-input bg-background py-1.5 pl-8 pr-3 text-sm"
          />
        </div>

        {error && (
          <div
            role="alert"
            className="flex items-center justify-between rounded-lg border border-destructive/40 bg-destructive/10 px-4 py-3 text-sm text-destructive"
          >
            <span>{workspaceErrorMessage(error)}</span>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => {
                void schemaQuery.refetch()
                void glossaryQuery.refetch()
              }}
            >
              Retry
            </Button>
          </div>
        )}

        {isLoading ? (
          <p className="text-sm text-muted-foreground">
            Loading approved schema catalog...
          </p>
        ) : tab === 'tables' ? (
          <div className="space-y-6">
            <section
              aria-label="Approved analytics tables"
              className="grid gap-4 md:grid-cols-2"
            >
              {filteredTables.length === 0 ? (
                <p className="text-sm text-muted-foreground">
                  No matching tables found.
                </p>
              ) : (
                filteredTables.map((table) => (
                  <article
                    key={table.name}
                    className="rounded-lg border border-border bg-card p-4 space-y-3"
                  >
                    <div className="flex items-center justify-between">
                      <h2 className="font-mono text-sm font-semibold">
                        {table.schema}.{table.name}
                      </h2>
                      <span className="rounded bg-muted px-2 py-0.5 text-[11px] text-muted-foreground">
                        PK: {table.primaryKey.join(', ')}
                      </span>
                    </div>
                    <table className="w-full text-left text-xs">
                      <thead className="border-b border-border text-muted-foreground">
                        <tr>
                          <th className="py-1.5 font-medium">Column</th>
                          <th className="py-1.5 font-medium">Type</th>
                          <th className="py-1.5 font-medium">Nullable</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-border">
                        {table.columns.map((col) => (
                          <tr key={col.name}>
                            <td className="py-1.5 font-mono">{col.name}</td>
                            <td className="py-1.5 text-muted-foreground">
                              {col.dataType}
                            </td>
                            <td className="py-1.5 text-muted-foreground">
                              {col.nullable ? 'yes' : 'no'}
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </article>
                ))
              )}
            </section>

            {schemaQuery.data && schemaQuery.data.relationships.length > 0 && (
              <section
                aria-label="Approved relationships"
                className="rounded-lg border border-border bg-card p-4 space-y-2"
              >
                <h2 className="text-sm font-semibold">
                  Approved Join Relationships (FK → PK)
                </h2>
                <ul className="space-y-1 font-mono text-xs text-muted-foreground">
                  {schemaQuery.data.relationships.map((rel) => (
                    <li
                      key={`${rel.fromTable}.${rel.fromColumn}->${rel.toTable}.${rel.toColumn}`}
                    >
                      analytics.{rel.fromTable}.{rel.fromColumn} → analytics.
                      {rel.toTable}.{rel.toColumn}
                    </li>
                  ))}
                </ul>
              </section>
            )}
          </div>
        ) : (
          <div className="space-y-6">
            <section aria-label="Business metrics" className="space-y-3">
              <h2 className="text-base font-semibold">Approved Metrics</h2>
              {filteredMetrics.length === 0 ? (
                <p className="text-sm text-muted-foreground">
                  No matching metrics found.
                </p>
              ) : (
                <div className="grid gap-4 md:grid-cols-2">
                  {filteredMetrics.map((metric) => (
                    <article
                      key={metric.id}
                      className="rounded-lg border border-border bg-card p-4 space-y-2"
                    >
                      <div className="flex items-center justify-between">
                        <h3 className="text-sm font-semibold">
                          {metric.displayName}
                        </h3>
                        <span className="font-mono text-[11px] text-muted-foreground">
                          {metric.id}
                        </span>
                      </div>
                      <p className="text-xs text-muted-foreground">
                        {metric.description}
                      </p>
                      <div className="flex flex-wrap gap-2 pt-1 text-[11px]">
                        <span className="rounded bg-muted px-2 py-0.5">
                          Grain: analytics.{metric.grain}
                        </span>
                        <span className="rounded bg-muted px-2 py-0.5 font-mono">
                          {metric.calculationRule}
                        </span>
                      </div>
                      {metric.synonyms.length > 0 && (
                        <p className="text-[11px] text-muted-foreground">
                          Synonyms: {metric.synonyms.join(', ')}
                        </p>
                      )}
                    </article>
                  ))}
                </div>
              )}
            </section>

            <section aria-label="Business dimensions" className="space-y-3">
              <h2 className="text-base font-semibold">Approved Dimensions</h2>
              {filteredDimensions.length === 0 ? (
                <p className="text-sm text-muted-foreground">
                  No matching dimensions found.
                </p>
              ) : (
                <div className="grid gap-4 md:grid-cols-2">
                  {filteredDimensions.map((dim) => (
                    <article
                      key={dim.id}
                      className="rounded-lg border border-border bg-card p-4 space-y-1.5"
                    >
                      <div className="flex items-center justify-between">
                        <h3 className="text-sm font-semibold">
                          {dim.displayName}
                        </h3>
                        <span className="font-mono text-[11px] text-muted-foreground">
                          {dim.id}
                        </span>
                      </div>
                      <p className="text-xs text-muted-foreground">
                        {dim.description}
                      </p>
                      {dim.synonyms.length > 0 && (
                        <p className="text-[11px] text-muted-foreground">
                          Synonyms: {dim.synonyms.join(', ')}
                        </p>
                      )}
                    </article>
                  ))}
                </div>
              )}
            </section>
          </div>
        )}
      </main>
    </div>
  )
}
