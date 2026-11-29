import type {
  ChartSuggestion,
  QueryMetrics,
  QueryResult,
} from '@/features/workspace/workspaceTypes'

export type QueryHistoryStatus =
  | 'PROCESSING'
  | 'NEEDS_CLARIFICATION'
  | 'COMPLETED'
  | 'UNSUPPORTED_QUERY'
  | 'FAILED'

export type QueryHistoryItem = {
  id: string
  conversationId: string
  conversationTitle: string
  status: QueryHistoryStatus
  sql: string | null
  metrics: QueryMetrics | null
  createdAt: string
}

export type QueryHistoryPage = {
  items: QueryHistoryItem[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  hasMore: boolean
}

export type QueryDetail = {
  id: string
  conversationId: string
  status: QueryHistoryStatus
  sql: string | null
  result: QueryResult | null
  assumptions: string[]
  metrics: QueryMetrics | null
  suggestedChart: ChartSuggestion | null
  createdAt: string
}

export type QueryHistoryFilterParams = {
  page: number
  size: number
  search?: string
  status?: QueryHistoryStatus | ''
  from?: string
  to?: string
}

export type SchemaColumn = {
  name: string
  dataType: string
  precision: number | null
  scale: number | null
  nullable: boolean
}

export type SchemaTable = {
  name: string
  schema: string
  primaryKey: string[]
  columns: SchemaColumn[]
}

export type SchemaRelationship = {
  fromTable: string
  fromColumn: string
  toTable: string
  toColumn: string
}

export type SchemaResponse = {
  version: string
  businessTimezone: string
  tables: SchemaTable[]
  relationships: SchemaRelationship[]
}

export type MetricGlossaryItem = {
  id: string
  displayName: string
  description: string
  grain: string
  calculationRule: string
  operands: string[]
  requiredFilters: string[]
  allowedDimensions: string[]
  synonyms: string[]
}

export type DimensionGlossaryItem = {
  id: string
  displayName: string
  description: string
  kind: string
  table: string
  column: string
  synonyms: string[]
}

export type GlossaryResponse = {
  version: string
  businessTimezone: string
  metrics: MetricGlossaryItem[]
  dimensions: DimensionGlossaryItem[]
}
