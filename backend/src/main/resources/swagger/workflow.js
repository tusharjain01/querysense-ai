// Loaded by the same-origin Swagger initializer. State is lost on page reload.
const querySenseWorkflow = (() => {
  const idPlaceholder = '00000000-0000-0000-0000-000000000000'
  const versionPlaceholder = 2147483647
  const base = new URL('../', window.location.href)
  const apiPrefix = base.pathname + 'api/v1/'
  let csrf, token, conversationId, version, queryId

  function target(rawUrl) {
    const url = new URL(rawUrl, window.location.href)
    if (url.origin !== base.origin) return null
    if (url.pathname.startsWith(apiPrefix)) {
      return { url, route: url.pathname.slice(apiPrefix.length) }
    }
    if (url.pathname.startsWith(base.pathname + 'actuator/metrics') ||
        url.pathname === base.pathname + 'actuator/info') {
      return { url, route: 'actuator' }
    }
    return null
  }

  function json(value) {
    if (typeof value !== 'string') return value
    try {
      return JSON.parse(value)
    } catch {
      return undefined
    }
  }

  function setHeader(headers, key, value) {
    if (value && !Object.keys(headers).some(name => name.toLowerCase() === key.toLowerCase())) {
      headers[key] = value
    }
  }

  function request(req) {
    const endpoint = target(req.url)
    if (!endpoint) return req
    const { url, route } = endpoint
    const headers = req.headers ?? (req.headers = {})
    const sessionPost = req.method.toUpperCase() === 'POST' &&
      /^auth\/(register|login|refresh|logout)$/.test(route)
    if (sessionPost) setHeader(headers, 'X-XSRF-TOKEN', csrf)
    if (!sessionPost && route !== 'auth/csrf') {
      setHeader(headers, 'Authorization', token && 'Bearer ' + token)
    }

    const parts = route.split('/')
    if (parts[1] === idPlaceholder) {
      const id = parts[0] === 'conversations' ? conversationId : parts[0] === 'queries' ? queryId : null
      if (id) {
        parts[1] = id
        url.pathname = apiPrefix + parts.join('/')
        req.url = url.href
      }
    }

    const body = json(req.body)
    if (parts[0] === 'conversations' && parts[1] === conversationId &&
        body?.expectedVersion === versionPlaceholder && Number.isSafeInteger(version)) {
      req.body = JSON.stringify({ ...body, expectedVersion: version })
    }
    return req
  }

  function response(res) {
    const endpoint = target(res.url)
    if (!endpoint || res.status < 200 || res.status >= 300) return res
    const { route } = endpoint
    const payload = json(res.data ?? res.body ?? res.text)
    if (route === 'auth/csrf' && typeof payload?.token === 'string') csrf = payload.token
    if (route === 'auth/login' || route === 'auth/logout') {
      token = conversationId = version = queryId = undefined
    }
    if ((route === 'auth/login' || route === 'auth/refresh') &&
        typeof payload?.accessToken === 'string') token = payload.accessToken
    if (/^conversations(?:\/[^/]+(?:\/messages)?)?$/.test(route)) {
      const conversation = payload?.conversation ?? payload
      if (typeof conversation?.id === 'string' && Number.isSafeInteger(conversation.version)) {
        if (conversationId !== conversation.id) queryId = undefined
        conversationId = conversation.id
        version = conversation.version
        if (typeof payload?.queryId === 'string') queryId = payload.queryId
      } else if (res.status === 204 && route === 'conversations/' + conversationId) {
        conversationId = version = queryId = undefined
      }
    }
    return res
  }

  return { request, response }
})()
