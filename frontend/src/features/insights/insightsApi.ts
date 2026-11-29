import { api } from '@/features/auth/authClient'
import type {
  GlossaryResponse,
  QueryDetail,
  QueryHistoryFilterParams,
  QueryHistoryPage,
  SchemaResponse,
} from './insightsTypes'

export async function listQueryHistory(
  params: QueryHistoryFilterParams,
): Promise<QueryHistoryPage> {
  const query: Record<string, string | number> = {
    page: params.page,
    size: params.size,
  }
  if (params.search && params.search.trim().length > 0) {
    query.search = params.search.trim()
  }
  if (params.status) {
    query.status = params.status
  }
  if (params.from) {
    query.from = new Date(`${params.from}T00:00:00.000Z`).toISOString()
  }
  if (params.to) {
    query.to = new Date(`${params.to}T23:59:59.999Z`).toISOString()
  }
  const { data } = await api.get<QueryHistoryPage>('/queries', {
    params: query,
  })
  return data
}

export async function getQueryDetail(queryId: string): Promise<QueryDetail> {
  const { data } = await api.get<QueryDetail>(`/queries/${queryId}`)
  return data
}

export async function exportQueryCsv(queryId: string): Promise<string> {
  const { data } = await api.get<string>(`/queries/${queryId}/export`, {
    responseType: 'text',
  })
  return data
}

export async function getApprovedSchema(): Promise<SchemaResponse> {
  const { data } = await api.get<SchemaResponse>('/schema')
  return data
}

export async function getBusinessGlossary(): Promise<GlossaryResponse> {
  const { data } = await api.get<GlossaryResponse>('/schema/glossary')
  return data
}
