export type ConversationState =
  | 'CREATED'
  | 'ANALYZING'
  | 'AWAITING_CLARIFICATION'
  | 'GENERATING_SQL'
  | 'VALIDATING'
  | 'EXECUTING'
  | 'COMPLETED'
  | 'FAILED'

export type Conversation = {
  id: string
  title: string
  version: number
  status: ConversationState
  createdAt: string
  updatedAt: string
}

export type ConversationListResponse = {
  conversations: Conversation[]
  hasMore: boolean
}

export type ResponseType =
  'NEEDS_CLARIFICATION' | 'COMPLETED' | 'UNSUPPORTED_QUERY' | 'FAILED'

export type Message = {
  id: string
  turnId: string
  role: 'USER' | 'ASSISTANT'
  content: string
  responseType: ResponseType | null
  createdAt: string
}

export type MessageListResponse = {
  messages: Message[]
  hasMore: boolean
}

export type ClarificationOption = {
  id: string
  label: string
}

export type ClarificationQuestion = {
  field: string
  text: string
  options: ClarificationOption[]
}

export type ColumnType =
  'STRING' | 'DECIMAL' | 'INTEGER' | 'BOOLEAN' | 'DATE' | 'TIMESTAMP'

export type ColumnMeta = {
  name: string
  type: ColumnType
}

export type CellValue = string | number | boolean | null

export type QueryResult = {
  columns: ColumnMeta[]
  rows: CellValue[][]
  rowCount: number
  truncated: boolean
  executionTimeMs: number
}

export type QueryMetrics = {
  executionTimeMs: number
  totalProcessingTimeMs: number
  llmCalls: number
  inputTokens: number | null
  outputTokens: number | null
  totalTokens: number | null
}

export type ChartSuggestion = {
  type: 'BAR' | 'LINE' | 'PIE'
  xColumn: string
  yColumn: string
}

export type RawSendMessageResponse = {
  userMessage: Message
  assistantMessage: Message
  conversation: Conversation
  clarification: ClarificationQuestion | null
  queryId: string | null
  sql: string | null
  result: QueryResult | null
  assumptions: string[] | null
  metrics: QueryMetrics | null
  suggestedChart: ChartSuggestion | null
}

/** Discriminated union for assistant turn outcomes. */
export type SendMessageOutcome =
  | {
      kind: 'NEEDS_CLARIFICATION'
      userMessage: Message
      assistantMessage: Message
      conversation: Conversation
      clarification: ClarificationQuestion
    }
  | {
      kind: 'COMPLETED'
      userMessage: Message
      assistantMessage: Message
      conversation: Conversation
      queryId: string
      sql: string
      result: QueryResult
      assumptions: string[]
      metrics: QueryMetrics | null
      suggestedChart: ChartSuggestion | null
    }
  | {
      kind: 'UNSUPPORTED_QUERY'
      userMessage: Message
      assistantMessage: Message
      conversation: Conversation
      assumptions: string[]
    }
  | {
      kind: 'FAILED'
      userMessage: Message
      assistantMessage: Message
      conversation: Conversation
    }

export type TurnArtifact = {
  turnId: string
  outcome: SendMessageOutcome
}
