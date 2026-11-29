const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { runInNewContext } = require('node:vm')
const { strict: assert } = require('node:assert')
const { test } = require('node:test')

const source = readFileSync(resolve(__dirname, '../../main/resources/swagger/workflow.js'), 'utf8')
const base = 'https://example.invalid/demo/'
const placeholder = '00000000-0000-0000-0000-000000000000'

function workflow() {
  return runInNewContext(source + '\nquerySenseWorkflow', {
    URL, window: { location: { href: base + 'swagger-ui/index.html' } },
  })
}

test('carries same-origin headers and preserves explicit ones', () => {
  const flow = workflow()
  flow.response({ url: base + 'api/v1/auth/csrf', status: 200, text: '{"token":"masked"}' })
  const login = flow.request({ url: base + 'api/v1/auth/login', method: 'POST', headers: {} })
  assert.equal(login.headers['X-XSRF-TOKEN'], 'masked')
  flow.response({ url: login.url, status: 200, body: { accessToken: 'first' } })
  flow.response({ url: base + 'api/v1/auth/refresh', status: 200, data: { accessToken: 'rotated' } })
  const protectedUrl = base + 'api/v1/auth/me'
  assert.equal(flow.request({ url: protectedUrl, method: 'GET' }).headers.Authorization, 'Bearer rotated')
  assert.equal(flow.request({ url: protectedUrl, method: 'GET', headers: { authorization: 'explicit' } })
    .headers.authorization, 'explicit')
  assert.equal(flow.request({ url: 'https://elsewhere.invalid/demo/api/v1/auth/me', method: 'GET' }).headers,
    undefined)
  flow.response({ url: base + 'api/v1/auth/logout', status: 204 })
  assert.equal(flow.request({ url: protectedUrl, method: 'GET' }).headers.Authorization, undefined)
})

test('substitutes only reserved path IDs and version', () => {
  const flow = workflow()
  const conversations = base + 'api/v1/conversations'
  const conversationId = '11111111-1111-4111-8111-111111111111'
  const queryId = '22222222-2222-4222-8222-222222222222'
  flow.response({ url: conversations, status: 201, body: { id: conversationId, version: 0 } })
  const outgoing = flow.request({ url: conversations + '/' + placeholder + '/messages', method: 'POST',
    body: '{"content":"Show analytics","expectedVersion":2147483647}' })
  assert.equal(outgoing.url, conversations + '/' + conversationId + '/messages')
  assert.equal(JSON.parse(outgoing.body).expectedVersion, 0)
  flow.response({ url: outgoing.url, status: 201, body: { conversation: { id: conversationId, version: 2 }, queryId } })
  assert.equal(flow.request({ url: base + 'api/v1/queries/' + placeholder + '/export', method: 'GET' }).url,
    base + 'api/v1/queries/' + queryId + '/export')
  const explicit = flow.request({ url: outgoing.url, method: 'POST', body: '{"expectedVersion":0}' })
  assert.equal(JSON.parse(explicit.body).expectedVersion, 0)
})
