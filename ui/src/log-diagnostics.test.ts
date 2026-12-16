import { test } from 'node:test'
import assert from 'node:assert/strict'
import { logDiagnostic } from './log-diagnostics.ts'

test('known errors show a useful, reviewed diagnostic', () => {
  assert.deepEqual(logDiagnostic({ statusCode: 403, errorCode: 'model_not_authorized', errorMsg: 'secret' }), {
    code: 'model_not_authorized', message: '当前凭据没有访问该模型的权限。',
  })
})

test('unknown errors and raw messages never reach display', () => {
  const result = logDiagnostic({ statusCode: 500, errorCode: 'sk-secret', errorMsg: 'Bearer secret https://private/?token=secret' })
  assert.ok(result)
  assert.equal(result.code, undefined)
  assert.doesNotMatch(JSON.stringify(result), /secret|Bearer|https/)
})

test('status-only failures get a fallback, success and pending do not', () => {
  assert.ok(logDiagnostic({ statusCode: 502 }))
  assert.ok(logDiagnostic({ statusCode: 200, upstreamStatusCode: 429 }))
  assert.ok(logDiagnostic({ statusCode: 200, errorMsg: 'failure' }))
  assert.equal(logDiagnostic({ statusCode: 200 }), null)
  assert.equal(logDiagnostic({ statusCode: 0 }), null)
})

test('parses fixed upstream IO diagnostic into reviewed fields', () => {
  const errorMsg = 'upstream_io category=timeout stage=awaiting_upstream_response stream=true http_status=unknown body_bytes=123 messages=2 tools=-1'
  const result = logDiagnostic({ statusCode: 502, errorCode: 'upstream_io_error', errorMsg })
  assert.deepEqual(result?.io, { category: '超时', stage: '等待上游响应', stream: true, httpStatus: undefined, bodyBytes: 123, messages: 2, tools: -1 })
  assert.doesNotMatch(JSON.stringify(result), /upstream_io category=/)
  assert.equal(logDiagnostic({ statusCode: 500, errorCode: 'gateway_error', errorMsg })?.io, undefined)
})

test('rejects malicious, malformed, truncated or out-of-range diagnostics', () => {
  const valid = 'upstream_io category=tls stage=response_relay_io stream=false http_status=503 body_bytes=5 messages=0 tools=1'
  for (const message of [valid + ' secret', valid + '\n', valid.replace('tls', 'tls-secret'), valid.replace('response_relay_io', 'secret'), valid.replace('body_bytes=5', 'body_bytes=2147483648'), valid.replace('tools=1', 'tools=-2'), valid.slice(0, -2)]) {
    const result = logDiagnostic({ statusCode: 500, errorCode: 'upstream_io_error', errorMsg: message })
    assert.equal(result?.io, undefined)
    assert.doesNotMatch(JSON.stringify(result), /secret|category=/)
  }
  assert.equal(logDiagnostic({ statusCode: 500, errorCode: 'upstream_io_error', errorMsg: valid })?.io?.httpStatus, 503)
})
