/** JWT is checked by server.mjs. This proxy only forwards control/SSE, never media. */
export async function proxyStream(req, res, path, { algorithmOrigin, apiKey }) {
  if (!/^\/stream\/sessions(?:\/[A-Za-z0-9-]+(?:\/(?:offer|events))?)?$/.test(path)) {
    res.writeHead(404, { 'Content-Type': 'application/json' })
    res.end(JSON.stringify({ code: 404, message: '接口不存在' }))
    return
  }
  const abort = new AbortController()
  const disconnect = () => abort.abort()
  res.on('close', disconnect)
  const events = path.endsWith('/events')
  const timeout = events ? null : setTimeout(() => abort.abort(), 20000)
  try {
    let body
    if (req.method === 'POST') {
      const chunks = []
      let bytes = 0
      for await (const chunk of req) {
        bytes += chunk.length
        if (bytes > 70000) {
          res.writeHead(413, { 'Content-Type': 'application/json' })
          res.end(JSON.stringify({ code: 413, message: '请求过大' }))
          return
        }
        chunks.push(chunk)
      }
      body = Buffer.concat(chunks)
    }
    const upstream = await fetch(`${algorithmOrigin}/api/fall-detection${path}`, {
      method: req.method, signal: abort.signal, body,
      headers: { 'Content-Type': 'application/json', ...(apiKey ? { 'X-API-Key': apiKey } : {}) },
    })
    res.writeHead(upstream.status, {
      'Content-Type': upstream.headers.get('content-type') || 'application/json',
      'Cache-Control': 'no-cache, no-transform', 'X-Accel-Buffering': 'no',
    })
    if (!upstream.body) return res.end()
    for await (const chunk of upstream.body) {
      if (!res.write(chunk)) {
        await new Promise((resolve, reject) => {
          const cleanup = () => { res.off('drain', drained); res.off('close', closed) }
          const drained = () => { cleanup(); resolve() }
          const closed = () => { cleanup(); reject(new Error('disconnected')) }
          res.once('drain', drained)
          res.once('close', closed)
        })
      }
    }
    res.end()
  } catch (error) {
    if (!res.headersSent) {
      res.writeHead(502, { 'Content-Type': 'application/json' })
      res.end(JSON.stringify({ code: 502, message: '连续视频服务不可用，请检查算法服务与依赖' }))
    } else res.end()
  } finally {
    if (timeout) clearTimeout(timeout)
    res.off('close', disconnect)
  }
}
