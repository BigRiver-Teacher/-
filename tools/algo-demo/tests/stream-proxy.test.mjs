import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { proxyStream } from '../stream-proxy.mjs'

const listen = (server) => new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
const origin = (server) => `http://127.0.0.1:${server.address().port}`

test('stream proxy preserves signaling, internal API key, busy status and SSE', async () => {
  const seen = []
  const upstream = createServer(async (req, res) => {
    const chunks = []
    for await (const chunk of req) chunks.push(chunk)
    seen.push({ method: req.method, path: req.url, key: req.headers['x-api-key'],
      authorization: req.headers.authorization, body: Buffer.concat(chunks).toString() })
    if (req.url.endsWith('/events')) {
      res.writeHead(200, { 'Content-Type': 'text/event-stream' })
      res.end('data: {"status":"running"}\n\n')
    } else {
      res.writeHead(req.method === 'DELETE' ? 409 : 200, { 'Content-Type': 'application/json' })
      res.end(JSON.stringify({ code: req.method === 'DELETE' ? 409 : 200, data: { sdp: 'answer' } }))
    }
  })
  await listen(upstream)
  const proxy = createServer((req, res) => proxyStream(req, res, req.url, {
    algorithmOrigin: origin(upstream), apiKey: 'internal-only',
  }))
  await listen(proxy)
  try {
    const payload = JSON.stringify({ sdp: 'offer', type: 'offer' })
    const answer = await fetch(`${origin(proxy)}/stream/sessions/test/offer`, {
      method: 'POST', headers: { Authorization: 'Bearer browser-jwt' }, body: payload,
    })
    assert.equal((await answer.json()).data.sdp, 'answer')
    assert.equal(seen[0].key, 'internal-only')
    assert.equal(seen[0].authorization, undefined)
    assert.equal(seen[0].body, payload)
    assert.equal(seen[0].path, '/api/fall-detection/stream/sessions/test/offer')
    assert.equal((await fetch(`${origin(proxy)}/stream/sessions/test`, { method: 'DELETE' })).status, 409)
    const events = await fetch(`${origin(proxy)}/stream/sessions/test/events`)
    assert.match(events.headers.get('content-type'), /text\/event-stream/)
    assert.equal(events.headers.get('x-accel-buffering'), 'no')
    assert.match(await events.text(), /running/)
    assert.equal((await fetch(`${origin(proxy)}/stream/sessions/../private`)).status, 404)
  } finally {
    proxy.closeAllConnections()
    upstream.closeAllConnections()
    await Promise.all([new Promise(r => proxy.close(r)), new Promise(r => upstream.close(r))])
  }
})
