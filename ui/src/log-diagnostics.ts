import type { AuditLog } from './api'

// Exception messages may contain upstream responses, credentials, URLs or user input.
// Never render them (or unknown codes) verbatim; only display reviewed descriptions.
const descriptions: Record<string, string> = {
  missing_token: '请求缺少 API 凭据。',
  invalid_token: 'API 凭据无效或不可用。',
  missing_model: '请求未指定模型。',
  empty_body: '请求正文为空。',
  payload_too_large: '请求正文超过网关限制。',
  model_not_found: '请求的模型不存在或当前不可用。',
  model_not_authorized: '当前凭据没有访问该模型的权限。',
  no_available_channel: '当前没有可用的上游渠道。',
  rate_limit_exceeded: '请求触发限流或并发限制。',
  token_quota_exceeded: 'Token 配额已用尽。',
  user_group_call_time_restricted: '当前时间不在用户组允许的调用时段内。',
  stream_not_supported_for_protocol: '当前上游协议不支持流式调用。',
  upstream_io_error: '与上游通信时发生 I/O 异常。',
  gateway_error: '网关处理请求时发生异常。',
}

const categories: Record<string, string> = { timeout: '超时', dns: 'DNS 解析', tls: 'TLS', connect: '连接', io_error: 'I/O 异常' }
const stages: Record<string, string> = { awaiting_upstream_response: '等待上游响应', response_relay_io: '转发上游响应' }

function parseUpstreamIo(message: string | undefined) {
  if (typeof message !== 'string') return undefined
  const match = /^upstream_io category=(timeout|dns|tls|connect|io_error) stage=(awaiting_upstream_response|response_relay_io) stream=(true|false) http_status=(unknown|[1-9][0-9]{2}) body_bytes=(0|[1-9][0-9]{0,9}) messages=(-1|0|[1-9][0-9]{0,9}) tools=(-1|0|[1-9][0-9]{0,9})$/.exec(message)
  if (!match || match[0].length !== message.length) return undefined
  const bodyBytes = Number(match[5]), messages = Number(match[6]), tools = Number(match[7])
  if ([bodyBytes, messages, tools].some(value => value > 2147483647)) return undefined
  return { category: categories[match[1]], stage: stages[match[2]], stream: match[3] === 'true', httpStatus: match[4] === 'unknown' ? undefined : Number(match[4]), bodyBytes, messages, tools }
}

export function logDiagnostic(log: Pick<AuditLog, 'statusCode' | 'upstreamStatusCode' | 'errorCode' | 'errorMsg'>) {
  const code = log.errorCode && Object.prototype.hasOwnProperty.call(descriptions, log.errorCode) ? log.errorCode : undefined
  const failed = log.statusCode >= 400 || (log.upstreamStatusCode != null && log.upstreamStatusCode >= 400) || !!log.errorCode || !!log.errorMsg
  if (!failed) return null
  const io = code === 'upstream_io_error' ? parseUpstreamIo(log.errorMsg) : undefined
  return {
    code,
    message: code ? descriptions[code] : '调用失败，未提供可安全展示的错误详情。请结合状态码和 Request ID 排查。',
    ...(io ? { io } : {}),
  }
}
