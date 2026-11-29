import axios from 'axios'
import { api } from '@/features/auth/authClient'
import type {
  Conversation,
  ConversationListResponse,
  MessageListResponse,
  RawSendMessageResponse,
  SendMessageOutcome,
} from './workspaceTypes'

export async function listConversations(): Promise<ConversationListResponse> {
  const { data } = await api.get<ConversationListResponse>('/conversations', {
    params: { size: 50 },
  })
  return data
}

export async function createConversation(title: string): Promise<Conversation> {
  const { data } = await api.post<Conversation>('/conversations', { title })
  return data
}

export async function getConversation(id: string): Promise<Conversation> {
  const { data } = await api.get<Conversation>(`/conversations/${id}`)
  return data
}

export async function renameConversation(
  id: string,
  title: string,
  expectedVersion: number,
): Promise<Conversation> {
  const { data } = await api.patch<Conversation>(`/conversations/${id}`, {
    title,
    expectedVersion,
  })
  return data
}

export async function deleteConversation(id: string): Promise<void> {
  await api.delete(`/conversations/${id}`)
}

export async function listMessages(
  conversationId: string,
): Promise<MessageListResponse> {
  const { data } = await api.get<MessageListResponse>(
    `/conversations/${conversationId}/messages`,
    { params: { size: 100 } },
  )
  return data
}

export async function sendMessage(params: {
  conversationId: string
  content: string
  expectedVersion: number
  clientMessageId: string
}): Promise<SendMessageOutcome> {
  const { data } = await api.post<RawSendMessageResponse>(
    `/conversations/${params.conversationId}/messages`,
    {
      content: params.content,
      expectedVersion: params.expectedVersion,
    },
    {
      headers: {
        'Idempotency-Key': params.clientMessageId,
      },
      timeout: 30_000,
    },
  )
  return toSendMessageOutcome(data)
}

export function toSendMessageOutcome(
  raw: RawSendMessageResponse,
): SendMessageOutcome {
  const type = raw.assistantMessage.responseType
  if (type === 'NEEDS_CLARIFICATION' && raw.clarification) {
    return {
      kind: 'NEEDS_CLARIFICATION',
      userMessage: raw.userMessage,
      assistantMessage: raw.assistantMessage,
      conversation: raw.conversation,
      clarification: raw.clarification,
    }
  }
  if (type === 'COMPLETED' && raw.queryId && raw.sql && raw.result) {
    return {
      kind: 'COMPLETED',
      userMessage: raw.userMessage,
      assistantMessage: raw.assistantMessage,
      conversation: raw.conversation,
      queryId: raw.queryId,
      sql: raw.sql,
      result: raw.result,
      assumptions: raw.assumptions ?? [],
      metrics: raw.metrics,
      suggestedChart: raw.suggestedChart,
    }
  }
  if (type === 'UNSUPPORTED_QUERY') {
    return {
      kind: 'UNSUPPORTED_QUERY',
      userMessage: raw.userMessage,
      assistantMessage: raw.assistantMessage,
      conversation: raw.conversation,
      assumptions: raw.assumptions ?? [],
    }
  }
  return {
    kind: 'FAILED',
    userMessage: raw.userMessage,
    assistantMessage: raw.assistantMessage,
    conversation: raw.conversation,
  }
}

export async function downloadQueryCsv(queryId: string): Promise<void> {
  const response = await api.get<Blob>(`/queries/${queryId}/export`, {
    responseType: 'blob',
  })
  const url = URL.createObjectURL(response.data)
  const link = document.createElement('a')
  link.href = url
  link.download = `query-${queryId}.csv`
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

export function workspaceErrorMessage(error: unknown): string {
  if (!axios.isAxiosError<{ code?: string; message?: string }>(error)) {
    return 'A network or unexpected error occurred. Please try again.'
  }
  if (!error.response) {
    return 'Unable to reach the server. Check your connection and try again.'
  }
  switch (error.response.data?.code) {
    case 'UNAUTHENTICATED':
      return 'Your session has expired. Please sign in again.'
    case 'SESSION_VERSION_CONFLICT':
      return 'This conversation was updated elsewhere. Refreshing to the latest version.'
    case 'PROCESSING':
      return 'Another turn is currently processing in this conversation. Please wait a moment.'
    case 'IDEMPOTENCY_CONFLICT':
      return 'That request ID was already used with a different message.'
    case 'RATE_LIMIT_EXCEEDED':
    case 'PROVIDER_RATE_LIMITED':
      return 'Request quota or rate limit reached. Please wait briefly and retry.'
    case 'LLM_UNAVAILABLE':
      return 'The AI provider is temporarily unavailable. Please try again shortly.'
    case 'QUERY_TIMEOUT':
      return 'The analytics query exceeded the timeout limit.'
    case 'SQL_POLICY_VIOLATION':
      return 'The generated query did not pass the SQL security policy.'
    case 'INVALID_INTENT':
      return 'Could not resolve a valid analytics intent from that input.'
    case 'NOT_FOUND':
      return 'This conversation or query was not found.'
    default:
      return 'The request could not be completed. Please try again.'
  }
}
