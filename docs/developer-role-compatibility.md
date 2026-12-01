# developer 角色兼容（Chat Completions）

客户端仍使用原有 `/v1/chat/completions`，无需改 DSH 配置、数据库或渠道配置。

## 行为

1. 首次请求保留原有消息，包括 `developer`；支持该角色的上游继续原样使用。
2. 仅当 OpenAI Chat Completions 上游返回 HTTP 400/422，且标准 JSON `error.message` 明确指出 `developer` 角色不支持/不在允许列表中时，将 `messages` 中精确匹配的 `developer` 改为 `system`，同一渠道最多重试一次。
   已覆盖 DeepSeek 的反序列化错误：`messages[n].role: unknown variant \`developer\`, expected one of ...`。识别同时限定消息 role 字段和精确的 developer 枚举值，避免把其他字段或其他角色的枚举错误当成角色降级信号。
3. 消息内容、顺序、工具调用/结果关联及其他请求字段保持不变。原始客户端请求不被覆盖；切换渠道时重新判断。
4. 流式和非流式共用此逻辑。错误检查发生在向客户端提交响应之前，成功 SSE 不会被整包缓冲，也不会重放已开始的生成。
5. 其他 400/422、鉴权/限流/服务端错误及无法识别的错误按原有逻辑处理。最终重试失败时仍返回上游最终错误。

既有 stream_options 兼容重试保持不变。如果启用 stream usage 自动注入，可能先移除该注入再进行角色兼容重试；最坏为原请求加两次兼容重试，而不是无限重试。

## 限制

- 这是旧协议降级：`system` 无法完整表达新版协议里 system/developer 的优先级差别。
- 为保留支持方行为且避免异构模型能力缓存错误，每次遇到不支持的上游都可能多一次失败校验请求及对应延迟。
- 只识别标准 JSON 错误和明确的英文角色拒绝信息；不对任意 400 猜测、重试。错误体检查最多 64 KiB。
- 只涉及 Chat Completions 渠道；Responses 和 Anthropic 的既有协议转换未改变。
- 本地测试使用 localhost 模拟上游，不代表已完成实际供应商联调或线上部署。

## 验证

使用 JDK 21 执行：

```powershell
mvn test
```

测试覆盖原样透传、指定错误降级、消息/工具字段保持、无关错误不重试、重试上限、SSE 和 stream usage 既有兼容逻辑。

代码更新后需要重新构建并部署/重启网关服务才会生效；不会更新已经运行的旧进程。
