import { expect, test, type Page } from '@playwright/test'

type MockMessage = {
  id: string
  turnId: string
  role: 'USER' | 'ASSISTANT'
  content: string
  responseType: string | null
  createdAt: string
}

async function setupMockApi(
  page: Page,
  options?: { failNextMessage?: boolean },
) {
  let failOnce = options?.failNextMessage ?? false
  let loggedIn = false
  let version = 0
  let convCreated = false
  const messages: MockMessage[] = []
  const convId = '11111111-1111-1111-1111-111111111111'
  const queryId = '22222222-2222-2222-2222-222222222222'
  let status = 'CREATED'

  await page.route('**/api/v1/**', async (route) => {
    const req = route.request()
    const url = new URL(req.url())
    const path = url.pathname
    const method = req.method()

    if (path === '/api/v1/health/ready') {
      return route.fulfill({ status: 200, json: { status: 'UP' } })
    }
    if (path === '/api/v1/auth/csrf') {
      return route.fulfill({ status: 200, json: { token: 'mock-csrf' } })
    }
    if (path === '/api/v1/auth/register') {
      return route.fulfill({
        status: 201,
        json: { id: 'u-1', email: 'e2e@example.invalid' },
      })
    }
    if (path === '/api/v1/auth/login') {
      loggedIn = true
      return route.fulfill({
        status: 200,
        json: {
          accessToken: 'mock-jwt',
          expiresInSeconds: 300,
          user: { id: 'u-1', email: 'e2e@example.invalid' },
        },
      })
    }
    if (path === '/api/v1/auth/refresh') {
      if (!loggedIn) {
        return route.fulfill({ status: 401, json: { code: 'UNAUTHORIZED' } })
      }
      return route.fulfill({
        status: 200,
        json: {
          accessToken: 'mock-jwt',
          expiresInSeconds: 300,
          user: { id: 'u-1', email: 'e2e@example.invalid' },
        },
      })
    }
    if (path === '/api/v1/conversations' && method === 'GET') {
      return route.fulfill({
        status: 200,
        json: {
          conversations: convCreated
            ? [
                {
                  id: convId,
                  title: 'New conversation',
                  version,
                  status,
                  createdAt: '2026-11-29T10:00:00Z',
                  updatedAt: '2026-11-29T10:00:00Z',
                },
              ]
            : [],
          hasMore: false,
        },
      })
    }
    if (path === '/api/v1/conversations' && method === 'POST') {
      convCreated = true
      return route.fulfill({
        status: 201,
        json: {
          id: convId,
          title: 'New conversation',
          version: 0,
          status: 'CREATED',
          createdAt: '2026-11-29T10:00:00Z',
          updatedAt: '2026-11-29T10:00:00Z',
        },
      })
    }
    if (path === `/api/v1/conversations/${convId}` && method === 'GET') {
      return route.fulfill({
        status: 200,
        json: {
          id: convId,
          title: 'New conversation',
          version,
          status,
          createdAt: '2026-11-29T10:00:00Z',
          updatedAt: '2026-11-29T10:00:00Z',
        },
      })
    }
    if (
      path === `/api/v1/conversations/${convId}/messages` &&
      method === 'GET'
    ) {
      return route.fulfill({ status: 200, json: { messages, hasMore: false } })
    }
    if (
      path === `/api/v1/conversations/${convId}/messages` &&
      method === 'POST'
    ) {
      if (failOnce) {
        failOnce = false
        return route.fulfill({
          status: 503,
          json: {
            status: 503,
            code: 'LLM_UNAVAILABLE',
            message: 'The AI provider is temporarily unavailable.',
            traceId: 'trace-1',
            fieldErrors: [],
          },
        })
      }
      const body = req.postDataJSON() as { content: string }
      const turnId = `turn-${messages.length + 1}`
      const userMsg: MockMessage = {
        id: `u-${messages.length + 1}`,
        turnId,
        role: 'USER',
        content: body.content,
        responseType: null,
        createdAt: '2026-11-29T10:00:01Z',
      }
      messages.push(userMsg)
      version += 2

      if (body.content === 'Show analytics') {
        status = 'AWAITING_CLARIFICATION'
        const assistantMsg: MockMessage = {
          id: `a-${messages.length + 1}`,
          turnId,
          role: 'ASSISTANT',
          content: 'What kind of analytics result do you want?',
          responseType: 'NEEDS_CLARIFICATION',
          createdAt: '2026-11-29T10:00:02Z',
        }
        messages.push(assistantMsg)
        return route.fulfill({
          status: 201,
          json: {
            userMessage: userMsg,
            assistantMessage: assistantMsg,
            conversation: {
              id: convId,
              title: 'New conversation',
              version,
              status,
              createdAt: '2026-11-29T10:00:00Z',
              updatedAt: '2026-11-29T10:00:02Z',
            },
            clarification: {
              field: 'OPERATION',
              text: 'What kind of analytics result do you want?',
              options: [
                { id: 'operation:LIST', label: 'List' },
                { id: 'operation:AGGREGATION', label: 'Aggregation' },
              ],
            },
            queryId: null,
            sql: null,
            result: null,
            assumptions: [],
            metrics: null,
            suggestedChart: null,
          },
        })
      }

      if (body.content === 'operation:LIST') {
        status = 'AWAITING_CLARIFICATION'
        const assistantMsg: MockMessage = {
          id: `a-${messages.length + 1}`,
          turnId,
          role: 'ASSISTANT',
          content: 'Which analytics records should I use?',
          responseType: 'NEEDS_CLARIFICATION',
          createdAt: '2026-11-29T10:00:03Z',
        }
        messages.push(assistantMsg)
        return route.fulfill({
          status: 201,
          json: {
            userMessage: userMsg,
            assistantMessage: assistantMsg,
            conversation: {
              id: convId,
              title: 'New conversation',
              version,
              status,
              createdAt: '2026-11-29T10:00:00Z',
              updatedAt: '2026-11-29T10:00:03Z',
            },
            clarification: {
              field: 'ENTITY',
              text: 'Which analytics records should I use?',
              options: [{ id: 'entity:orders', label: 'Orders' }],
            },
            queryId: null,
            sql: null,
            result: null,
            assumptions: [],
            metrics: null,
            suggestedChart: null,
          },
        })
      }

      status = 'COMPLETED'
      const assistantMsg: MockMessage = {
        id: `a-${messages.length + 1}`,
        turnId,
        role: 'ASSISTANT',
        content: 'Query executed successfully (1 rows returned in 18 ms).',
        responseType: 'COMPLETED',
        createdAt: '2026-11-29T10:00:04Z',
      }
      messages.push(assistantMsg)
      return route.fulfill({
        status: 201,
        json: {
          userMessage: userMsg,
          assistantMessage: assistantMsg,
          conversation: {
            id: convId,
            title: 'New conversation',
            version,
            status,
            createdAt: '2026-11-29T10:00:00Z',
            updatedAt: '2026-11-29T10:00:04Z',
          },
          clarification: null,
          queryId,
          sql: 'SELECT analytics.orders.order_id, analytics.orders.total_amount FROM analytics.orders LIMIT :limit',
          result: {
            columns: [
              { name: 'order_id', type: 'INTEGER' },
              { name: 'total_amount', type: 'DECIMAL' },
            ],
            rows: [[101, 4500]],
            rowCount: 1,
            truncated: false,
            executionTimeMs: 18,
          },
          assumptions: ['Default limit 100 applied'],
          metrics: {
            executionTimeMs: 18,
            totalProcessingTimeMs: 120,
            llmCalls: 2,
            inputTokens: 200,
            outputTokens: 60,
            totalTokens: 260,
          },
          suggestedChart: {
            type: 'BAR',
            xColumn: 'order_id',
            yColumn: 'total_amount',
          },
        },
      })
    }

    if (path === '/api/v1/queries' && method === 'GET') {
      return route.fulfill({
        status: 200,
        json: {
          items: [
            {
              id: queryId,
              conversationId: convId,
              conversationTitle: 'New conversation',
              status: 'COMPLETED',
              sql: 'SELECT analytics.orders.order_id FROM analytics.orders LIMIT :limit',
              metrics: {
                executionTimeMs: 18,
                totalProcessingTimeMs: 120,
                llmCalls: 2,
                inputTokens: 200,
                outputTokens: 60,
                totalTokens: 260,
              },
              createdAt: '2026-11-29T10:00:04Z',
            },
          ],
          page: 0,
          size: 20,
          totalElements: 1,
          totalPages: 1,
          hasMore: false,
        },
      })
    }

    if (path === '/api/v1/schema') {
      return route.fulfill({
        status: 200,
        json: {
          version: 'v1',
          businessTimezone: 'Asia/Kolkata',
          tables: [
            {
              name: 'orders',
              schema: 'analytics',
              primaryKey: ['order_id'],
              columns: [
                {
                  name: 'order_id',
                  dataType: 'BIGINT',
                  precision: null,
                  scale: null,
                  nullable: false,
                },
              ],
            },
          ],
          relationships: [],
        },
      })
    }

    if (path === '/api/v1/schema/glossary') {
      return route.fulfill({
        status: 200,
        json: {
          version: 'v1',
          businessTimezone: 'Asia/Kolkata',
          metrics: [
            {
              id: 'REVENUE',
              displayName: 'Revenue',
              description: 'Sum of completed order total_amount',
              grain: 'orders',
              calculationRule: 'sum(x)',
              operands: ['analytics.orders.total_amount'],
              requiredFilters: ['analytics.orders.status = COMPLETED'],
              allowedDimensions: ['CITY'],
              synonyms: ['revenue'],
            },
          ],
          dimensions: [],
        },
      })
    }

    return route.fulfill({ status: 404, json: { code: 'NOT_FOUND' } })
  })
}

test('register, login, new chat, option & free-text clarification, results, reload, and Phase 14 pages', async ({
  page,
}) => {
  await setupMockApi(page)

  await page.goto('/')
  await page.getByLabel('Email').fill('e2e@example.invalid')
  await page.getByLabel('Password').fill('Playwright-Test-Password-123')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(
    page.getByText('Account created. Sign in to continue.'),
  ).toBeVisible()

  await page.getByLabel('Email').fill('e2e@example.invalid')
  await page.getByLabel('Password').fill('Playwright-Test-Password-123')
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page).toHaveURL(/\/workspace/)
  const tour = page.getByRole('dialog')
  await expect(
    tour.getByRole('heading', { name: 'Welcome to QuerySense AI' }),
  ).toBeVisible()
  await tour.getByRole('button', { name: 'Take the tour' }).click()
  await expect(
    tour.getByRole('heading', { name: 'Ask questions in plain English' }),
  ).toBeVisible()
  await tour.getByRole('button', { name: 'Next' }).click()
  await expect(
    tour.getByRole('link', { name: 'Open Schema Explorer' }),
  ).toHaveAttribute('href', '/schema')
  await tour.getByRole('button', { name: 'Next' }).click()
  await expect(
    tour.getByRole('link', { name: 'Open Business Glossary' }),
  ).toHaveAttribute('href', '/schema?tab=glossary')
  await tour.getByRole('button', { name: 'Finish tour' }).click()

  await page.getByRole('button', { name: /New conversation/i }).click()
  await page.getByRole('button', { name: 'Show analytics' }).click()
  await expect(
    page
      .getByRole('region', { name: 'Clarification required' })
      .getByText(/What kind of analytics result do you want/i),
  ).toBeVisible()

  // Option selection clarification
  await page.getByRole('button', { name: 'List' }).click()
  await expect(
    page
      .getByRole('region', { name: 'Clarification required' })
      .getByText(/Which analytics records should I use/i),
  ).toBeVisible()

  // Free-text clarification reply
  await page
    .getByRole('textbox', { name: 'Custom clarification answer' })
    .fill('orders please')
  await page.getByRole('button', { name: 'Reply' }).click()
  await expect(page.getByRole('tab', { name: /Table/i })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Export CSV' })).toBeVisible()
  await page.getByRole('tab', { name: 'Chart' }).click()
  await expect(page.getByLabel('Query chart visualization')).toBeVisible()

  // Reload preserves conversation
  await page.reload()
  await expect(page.getByText('Show analytics')).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  // Navigate to Phase 14 pages
  await page.getByRole('link', { name: 'History' }).click()
  await expect(page).toHaveURL(/\/history/)
  await expect(page.getByText('18 ms')).toBeVisible()

  await page.getByRole('link', { name: 'Schema' }).click()
  await expect(page).toHaveURL(/\/schema/)
  await expect(page.getByText('analytics.orders')).toBeVisible()

  await page.getByRole('link', { name: 'Settings' }).click()
  await expect(page).toHaveURL(/\/settings/)
  await expect(page.getByText('Preferences & Settings')).toBeVisible()
})

test('recovers from transient provider error on retry', async ({ page }) => {
  await setupMockApi(page, { failNextMessage: true })

  await page.goto('/login')
  await page.getByLabel('Email').fill('e2e@example.invalid')
  await page.getByLabel('Password').fill('Playwright-Test-Password-123')
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page).toHaveURL(/\/workspace/)
  const tour = page.getByRole('dialog')
  await expect(
    tour.getByRole('heading', { name: 'Welcome to QuerySense AI' }),
  ).toBeVisible()
  await tour.getByRole('button', { name: 'Skip tour' }).click()

  await page.getByRole('button', { name: /New conversation/i }).click()
  await page.getByRole('button', { name: 'Show analytics' }).click()
  await expect(page.getByRole('alert')).toBeVisible()

  // Retry succeeds
  await page.getByRole('button', { name: 'Show analytics' }).click()
  await expect(
    page
      .getByRole('region', { name: 'Clarification required' })
      .getByText(/What kind of analytics result do you want/i),
  ).toBeVisible()
})

test.describe('phone viewport', () => {
  test.use({
    viewport: { width: 375, height: 640 },
    isMobile: true,
    hasTouch: true,
  })

  test('uses the analytics workspace and navigation at a 375px phone width', async ({
    page,
  }) => {
    await setupMockApi(page)
    const expectNoPageOverflow = () =>
      expect
        .poll(() =>
          page.evaluate(
            () =>
              document.documentElement.scrollWidth -
              document.documentElement.clientWidth,
          ),
        )
        .toBe(0)

    await page.goto('/')
    await expectNoPageOverflow()
    await page.getByLabel('Email').fill('phone@example.invalid')
    await page.getByLabel('Password').fill('Playwright-Test-Password-123')
    await page.getByRole('button', { name: 'Create account' }).click()
    await expect(
      page.getByText('Account created. Sign in to continue.'),
    ).toBeVisible()
    await page.getByLabel('Email').fill('phone@example.invalid')
    await page.getByLabel('Password').fill('Playwright-Test-Password-123')
    await page.getByRole('button', { name: 'Sign in' }).click()
    await page.getByRole('button', { name: 'Skip tour' }).click()

    const menu = page.getByRole('button', { name: 'Open navigation menu' })
    const drawer = page.getByRole('dialog', { name: 'Workspace navigation' })
    await menu.tap()
    await expect(drawer).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(drawer).toBeHidden()
    await expect(menu).toBeFocused()
    await menu.tap()
    await drawer.getByRole('button', { name: 'New conversation' }).tap()
    await expect(drawer).toBeHidden()
    const composer = page.getByRole('textbox', {
      name: 'Ask an analytics question',
    })
    await composer.fill('Show analytics')
    await page.getByRole('button', { name: 'Send message' }).tap()
    await page.getByRole('button', { name: 'List', exact: true }).tap()
    const followUp = page.getByRole('region', {
      name: 'Clarification required',
    })
    await expect(
      followUp.getByText('Which analytics records should I use?'),
    ).toBeVisible()
    await page
      .getByRole('textbox', { name: 'Custom clarification answer' })
      .fill('orders please')
    await page.getByRole('button', { name: 'Reply' }).tap()
    await expect(page.getByRole('tab', { name: 'Table' })).toBeVisible()
    await expect(composer).toBeInViewport()
    await expectNoPageOverflow()

    await menu.tap()
    await drawer.getByRole('link', { name: 'History' }).tap()
    await expect(
      page.getByRole('heading', { name: 'Query History' }),
    ).toBeVisible()
    await expect(
      page
        .getByRole('region', { name: 'Query history results' })
        .getByText('18 ms', { exact: true }),
    ).toBeVisible()
    await expectNoPageOverflow()

    await page.getByRole('link', { name: 'Schema', exact: true }).tap()
    await expect(page.getByText('analytics.orders')).toBeVisible()
    await expectNoPageOverflow()

    await page.getByRole('link', { name: 'Settings', exact: true }).tap()
    await expect(
      page.getByRole('heading', { name: 'Preferences & Settings' }),
    ).toBeVisible()
    await expectNoPageOverflow()
  })
})
