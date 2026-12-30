// 測試用的外部程式：驗證簽章後，回覆庫存足夠；/broken 模擬故障
import { createHmac } from 'node:crypto'
import { createServer } from 'node:http'

const SECRET = 'e2e-program-shared-secret'

createServer((request, response) => {
  let body = ''
  request.on('data', (chunk) => (body += chunk))
  request.on('end', () => {
    if (request.method !== 'POST') return response.end('ok')
    const expected = `sha256=${createHmac('sha256', SECRET).update(`${request.headers['x-freeplm-timestamp']}.${body}`).digest('hex')}`
    if (request.headers['x-freeplm-signature'] !== expected) return response.writeHead(401).end()
    if (request.url === '/broken') return response.writeHead(500).end()
    response.writeHead(200, { 'Content-Type': 'application/json' })
    response.end(JSON.stringify({ result: 'PASS', message: '庫存足夠', outputs: {} }))
  })
}).listen(8080)
