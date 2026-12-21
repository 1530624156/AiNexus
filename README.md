# AiNexus AI Gateway

企业内部 AI 大模型网关：纯 HTTP 透明代理（OpenAI 兼容），提供统一鉴权、动态路由与多渠道容灾，带管理员/内部用户控制台；**无 Token 计费、无 C 端用户管理**。

> 设计禁忌：不引入 Spring AI / LangChain4j，不引入 WebFlux/Reactor。只做 HTTP 报文与原始 JSON/SSE 流的透传。

---

## 1. 技术栈

| 层 | 选型 | 说明 |
|---|---|---|
| 语言/运行时 | JDK 21 (LTS) | 虚拟线程完整支持 |
| Web | Spring Boot 3.3.5 + Servlet(Tomcat) | `spring.threads.virtual.enabled=true`，请求处理跑虚拟线程 |
| 上游转发 | OkHttp3 4.12 | 双实例连接池 + 流式 ResponseBody，见 `OkHttpConfig` |
| 持久层 | MySQL + MyBatis-Plus 3.5.7 | 渠道主表 `channel` + 模型绑定表 `channel_model` |
| 缓存/并发 | Redisson 3.34 | `RouteCacheService` 版本化 Token/路由缓存、渠道轮询 RAtomicLong、渠道并发 RSemaphore |
| 鉴权 | HandlerInterceptor | `Authorization: Bearer {Internal-Key}`，Mock 白名单 + Redis 集合 |

## 2. 架构

```
客户端(OpenAI SDK/curl)
   │  POST /v1/chat/completions   Authorization: Bearer {Internal-Key}
   ▼
InternalAuthInterceptor ── RouteCacheService 查 Redis Token 缓存，401 阻断无效 Token
   ▼
ChatController ── 仅解析 {model, stream} 两个字段, 请求体原文 byte[]
   ▼
ChannelService ── RouteCacheService 查 Redis model → 候选渠道缓存
   │    启动/每 60 秒由 MySQL channel + channel_model + gateway_token 预热；请求期不查 MySQL
   │    Redis 挂时使用本机快照；一个渠道可绑定多个模型；同模型多渠道先按 priority，再按 weight 分配
   │    Redis RAtomicLong 做跨实例轮询，RSemaphore 控制渠道 maxConcurrent
   ▼
ProxyService ── 透明透传
   ├─ 替换 Base URL + Authorization: Bearer {真实厂商 Key}
   ├─ 剥离 hop-by-hop 头(Host/Connection/Content-Length/Transfer-Encoding...)
   ├─ 流式: Accept: text/event-stream, 逐 chunk 读上游 → write → flush 回下游
   ├─ 多渠道容灾: 连接失败/5xx/429 → 自动切换下一渠道
   └─ 客户端断开/上游中断 → call.cancel() 归还连接
```

### 降级链路（高可用第一原则）

| 组件故障 | 行为 |
|---|---|
| MySQL 不可用 | `initialization-fail-timeout=-1` 启动不快速失败；路由降级到本机快照/配置静态渠道，健康检查不判死 |
| Redis 不可用 | `RedisSupport` 警告后进入降级模式：鉴权与路由走本机快照、轮询走本地计数器、分布式限流与熔断暂时关闭；后台每 15s 自动重连恢复 |
| 上游渠道挂 | 连接失败 / HTTP 5xx / 429 → 自动 failover 到下一渠道，同时累计连续失败；达到 5 次后 Redis 熔断 5 分钟 |

### 流量控制与审计

- `gateway_token.rate_limit_config` 使用 JSON 配置应用级分布式限流，例如 `{"permitsPerSecond":5}`。限流范围默认为 `app_name`，命中时返回 OpenAI 风格 `429 rate_limit_exceeded`。
- 熔断状态保存在 Redis；渠道连续失败阈值为 5，冷却期为 300 秒。`channel.failure_count` 由虚拟线程异步回写，供运营观测，Redis 状态才是实时选路权威。
- `request_audit_log` 记录应用、模型、最终尝试渠道、近似 prompt token、状态码、耗时与截断错误摘要。日志写入在虚拟线程执行，绝不阻塞 SSE 响应。
- 审计是**两段式**写入：请求进入转发链路时先落一条 `status_code = 0`（处理中）的记录，请求结束时按 `request_id` 更新同一条记录（`uk_audit_request_id` 唯一键保证不重复）。因此**“客户端卡住但后台也看不到日志”意味着请求已经卡在转发链路里**，而不是没到网关；卡死或被 kill 的请求会以 `status_code = 0` 留在调用日志中，管理端显示为“处理中”。处理中记录不参与用量、配额、排行榜和概览统计，避免中断请求污染运营数据。
- 全局并发准入与渠道并发许可都必须有界：全局排队超时由网关设置的 `queueTimeoutSeconds` 控制，超时统一按 `429 rate_limit_exceeded` 拒绝而不是无限挂起。渠道许可拿不到会立即切换候选渠道；持有超过租约的 SSE 会自动续租，防止长流绕过渠道并发上限。
- 审计 `prompt_tokens` 是纯文本消息的 `字符数 / 4` 近似值；复杂多模态请求记录为 `NULL`，不伪造厂商精确 token。

## 3. 快速开始

```bash
# 默认 java 是 1.8 的话, 先切 JDK21
set JAVA_HOME=C:\Program Files\Java\jdk-21
set PATH=%JAVA_HOME%\bin;%PATH%

# 不用 MySQL/Redis 也能跑: 自动进入降级模式, 使用配置里的静态渠道 mock-model → http://127.0.0.1:9999
mvn -DskipTests spring-boot:run
```

### 支付模块数据库升级

赞助支付已改为易支付协议。全新数据库执行 [V20__epay_sponsorship.sql](src/main/resources/sql/migration/V20__epay_sponsorship.sql)；若此前已经执行过旧版支付宝的 `V20__alipay_sponsorship.sql`，必须改为执行 [V21__migrate_alipay_sponsorship_to_epay.sql](src/main/resources/sql/migration/V21__migrate_alipay_sponsorship_to_epay.sql)。该升级会保留历史已支付订单，并关闭旧版仍待支付的支付宝订单，防止已下线的回调被错误入账。

### 用户反馈数据库升级

用户反馈保存在 `user_feedback` 表。已有数据库升级时执行 [V23__user_feedback.sql](src/main/resources/sql/migration/V23__user_feedback.sql)；未执行该脚本时，用户端“意见反馈”和管理端“用户反馈”接口会因缺表失败（不影响 `/v1` 转发）。

### 商业广告位数据库升级

广告位配置保存在 `ad_setting`（全局招商联系方式）与 `ad_slot`（三个广告位）两张表。已有数据库升级时执行 [V24__advertisement.sql](src/main/resources/sql/migration/V24__advertisement.sql)。未执行该脚本时，登录页与用户端不会展示广告卡片（公开接口失败被前端静默忽略），管理端“系统设置”中的广告位表单同样无法保存。

### 更新日志数据库升级

更新日志保存在 `release_note` 表。已有数据库升级时执行 [V31__release_note.sql](src/main/resources/sql/migration/V31__release_note.sql)；未执行该脚本时，管理端和用户端的“更新日志”页面接口会因缺表失败，不影响 `/v1` 转发。

### 发信日志数据库升级

发布更新日志时会向绑定了邮箱的启用账号发送 HTML 更新通知；每封邮件（更新通知与 SMTP 测试邮件）的发送结果都记录在 `mail_log` 表，管理端「发信日志」页可查看。已有数据库升级时执行 [V32__mail_log.sql](src/main/resources/sql/migration/V32__mail_log.sql)；未执行该脚本时，发布通知仍会正常发送，但发信日志接口会因缺表失败（邮件发送本身不受影响）。

### 动态表单

新增管理端「表单管理」和用户端「表单中心」。已有数据库先备份，再执行 [V33__dynamic_forms.sql](src/main/resources/sql/migration/V33__dynamic_forms.sql)；脚本默认 `USE ainexus`，使用其他库名时先调整。全新数据库的 [schema.sql](src/main/resources/sql/schema.sql) 已包含三张表。此项目不会自动执行迁移；未升级时表单接口会因缺表失败，不影响 `/v1` 转发。

- 管理员添加题目与布局，通过上移/下移排序。支持文本、多行文本、数字、日期、单选、多选、下拉、标题、说明和分隔线；可配置必填、选项、字数/数值上下限并预览。
- 「保存草稿」不改变当前公开版本；「发布」会创建不可变的新版本。「关闭收集」阻止后续填写，重新开放会发布新版本。历史答卷始终使用提交时的题目、选项和版本。
- 发布后用户可从「表单中心」打开，或使用复制的 `#form={id}` 链接。必须登录，账号密码、GitHub 和 CAS 登录均保留表单返回位置；不支持匿名填写或任意 HTML/JS 自定义组件。
- 可限制每账号跨全部版本只提交一次。后端通过同一表单行的事务锁协调提交、发布和关闭；客户端旧版本提交被拒绝，需重新加载。
- 后台支持分页、按上海时区自然日筛选和答卷详情。CSV 使用长表格式（每题一行）保留历史字段标签，含 UTF-8 BOM 并防护表格公式注入。每次最多导出 10,000 份答卷，生成内容同时受大小限制；超限需缩小日期范围。
- 表单管理及答卷仅接受已登录的 ADMIN 会话，旧的静态 `Admin-Authorization` 不能访问表单管理接口；用户不能读取其他用户答案。

验证：JDK 21 下执行 `mvn test`，前端执行 `npm --prefix ui run build`。浏览器 smoke 脚本为 [forms-smoke.cjs](ui/tests/forms-smoke.cjs)，设置 `PLAYWRIGHT_MODULE` 指向可用的 `playwright` 或 `@playwright/test` 模块后执行 `node ui/tests/forms-smoke.cjs`（默认使用 Windows Chrome，可通过 `CHROME_PATH` 调整）。该脚本通过 mock API 验证实际构建页面的登录返回、填写/校验、旧版提示、导航和创建发布，不等同于真实 MySQL 端到端验收。

### 活动与开奖

已有数据库备份后依次手动执行 [V34__activities.sql](src/main/resources/sql/migration/V34__activities.sql) 和 [V35__activity_archive.sql](src/main/resources/sql/migration/V35__activity_archive.sql)；已执行 V34 的数据库只需执行 V35。脚本默认使用 `ainexus`；项目不会自动迁移。新建数据库的 [schema.sql](src/main/resources/sql/schema.sql) 包含活动表及归档字段。

- 活动按赞助用户、所有用户、指定用户组或指定用户自动确定参与范围；赞助用户取截止前已支付的赞助订单，不受赞助排行榜前 20 名限制。禁用账号不参与，开奖时会再次排除禁用账号。
- 分别设置开始、结束和开奖时间。填写中奖人数时到开奖时间自动随机抽取；不填写时，由管理员到开奖时间后手动选择中奖者。定时任务会补偿未完成的活动，快照及开奖使用数据库事务锁防止重复执行。
- 管理员可归档和恢复活动；归档后用户端隐藏，自动开奖暂停，恢复后到期活动可能被补偿执行；参与和中奖记录保留。
- 活动进行期间展示实时符合条件的人数，页面每 15 秒刷新；结束后以定时任务生成的参与名单为准，并记录实际快照时间。账号启禁用和用户组成员目前没有完整历史：若任务延迟或服务停机，补偿时按当时现状读取，无法精确还原截止时刻；运营时请关注快照时间。时间使用服务端本地时区，部署时应统一时区。

### 模型目录

网关提供本地 OpenAI 兼容模型目录，不会查询上游厂商，数据来自当前预热的路由缓存：

```bash
curl http://localhost:8080/v1/models \
  -H "Authorization: Bearer sk-ainexus-dev-team-a"
```

返回格式为 OpenAI 兼容的 `{ "object": "list", "data": [...] }`；仅展示启用渠道中已绑定的模型及静态降级模型。

### 本地连通性验证（无需真实厂商 Key）

1. 启动 Mock 上游（模拟 OpenAI 兼容 SSE 服务）：
   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File tools\mock-upstream.ps1
   ```
2. 非流式：
   ```bash
   curl http://localhost:8080/v1/chat/completions \
     -H "Authorization: Bearer sk-ainexus-dev-team-a" -H "Content-Type: application/json" \
     -d "{\"model\":\"mock-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}"
   ```
3. SSE 流式：
   ```bash
   curl -N http://localhost:8080/v1/chat/completions \
     -H "Authorization: Bearer sk-ainexus-dev-team-a" -H "Content-Type: application/json" \
     -d "{\"model\":\"mock-model\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}"
   ```
   应看到多个 `data: {...}` chunk 依次到达（Mock 每 800ms 一块，网关逐块 flush 透传）。

### 会话亲和性与上游缓存

调用 `/v1/chat/completions` 时，可在 HTTP 请求头中携带 `X-AiNexus-Session-Id`，由调用方为每个会话生成并保存一个不含敏感信息的标识。同一会话的后续请求复用同一个值；新会话使用新的值。亲和性用于尽量将同一会话的请求路由到同一上游渠道，以提高复用上游提示词缓存的机会，并非鉴权凭据或会话历史存储。

```bash
curl http://localhost:8080/v1/chat/completions \
  -H "Authorization: Bearer $AINEXUS_API_KEY" \
  -H "Content-Type: application/json" \
  -H "X-AiNexus-Session-Id: conversation-7f31a2" \
  -d '{"model":"mock-model","messages":[{"role":"user","content":"你好"}]}'
```

- 标识为非空字符串，最长 256 个字符；头缺失或为空时沿用原有路由。此头仅供网关使用，不透传上游。
- 启用鉴权且鉴权成功时，绑定按令牌摘要、模型和会话 ID 隔离；关闭鉴权时不启用会话绑定。该功能独立于 prompt cache 开关。绑定存储在 Redis 中，访问时滑动续期 24 小时；Redis 不可用时降级为原有路由。
- 上游缓存由厂商控制，亲和性**不保证缓存命中**；是否缓存、匹配条件和有效期以厂商规则为准。调用方仍需提交所需的对话上下文，不能依赖网关或缓存保存会话状态。
- 亲和性不是渠道绑定保证：渠道不可用、限流或发生故障切换时，请求可能转至其他渠道；新渠道可能是**冷缓存**，导致首次请求延迟或成本增加。不要将缓存命中作为正确性条件。

### 接真实厂商

1. 新数据库执行 `src/main/resources/sql/schema.sql`；已有数据库按版本顺序执行 `src/main/resources/sql/migration/` 中尚未执行的脚本。升级 GitHub Star 准入时，必须执行 `V15__github_oauth_refresh_tokens.sql`；升级 Token 用量统计口径时，必须执行 `V16__normalize_audit_token_accounting.sql`。升级 GitHub 登录前，先执行 `SELECT github_login, COUNT(*) FROM account_github_binding GROUP BY github_login HAVING COUNT(*) > 1` 确认不存在重复值，再执行 `V17__github_login_unique_binding.sql`。升级登录方式时，按顺序执行包括 `V18__github_login_only.sql` 和 `V36__console_login_methods.sql` 在内的未执行迁移，配置步骤见第 5 节。启用用户组“允许调用时间”限制时，必须执行 `V19__user_group_allow_time.sql`。升级必填邮箱字段时，必须执行 `V27__account_email.sql`；存量账户会先获得占位邮箱，用户可在“账户设置”中自行维护。升级疯狂模式时，必须执行 `V28__gateway_crazy_mode.sql`；开启后会取消用户组和成员的 Token 配额、用户组并发限制。GitHub 登录仅允许已绑定系统账号的 GitHub 身份，登录时会刷新该绑定的 OAuth 凭据。若需要 GitHub OAuth 自动续期，还需在 GitHub OAuth App 的设置中开启 **Expire user authorization tokens**，然后让已绑定用户重新授权一次，以获取 refresh token。
2. 一个渠道可绑定多个模型。例如 BigModel 对接智谱并绑定三个 GLM 模型：
   ```sql
   INSERT INTO channel
       (name, provider, protocol, base_url, api_key, priority, weight, max_concurrent, default_test_model, status)
   VALUES
       ('BigModel-ZhiPu-Primary', 'zhipu', 'openai',
        'https://open.bigmodel.cn/api/paas/v4', 'sk-real-key',
        100, 10, 50, 'GLM-5.3', 1);

   SET @channel_id = LAST_INSERT_ID();
   INSERT INTO channel_model (channel_id, model_name, upstream_model_name, status) VALUES
       (@channel_id, 'GLM-5.3',       NULL, 1),
       (@channel_id, 'GLM-5.3-FLASH', NULL, 1),
       (@channel_id, 'GLM-5.2',       NULL, 1);
   ```
   `upstream_model_name` 可为空（原样透传），也可设置为厂商实际模型名实现内部模型别名映射。模型名可能区分大小写：例如对外暴露 `GLM-5.3` 时，可映射为厂商实际值 `glm-5.3`。
3. `priority` 数值越大越优先；只在相同优先级内按 `weight` 加权分配；`max_concurrent=0` 表示不限并发。渠道级许可会覆盖整个 SSE 生命周期，语义固定为“拿不到就换下一条渠道”：`tryAcquire(0, 1800s)` —— **等待时间为 0**（立即 failover，绝不阻塞调用方），**初始租约 30 分钟**（进程被杀/流中断后许可自动回收）。请求尚未结束时，后台每 10 分钟调用 `updateLeaseTime` 续租，因此允许长 SSE 而不会在 30 分钟后突破渠道并发上限。不要再退回两参数重载 `tryAcquire(1800, SECONDS)`：它的第一个参数是等待时间，会把请求挂 30 分钟，而且没有租约，Redis 计数会被永久扣减、重启也不会复位。
4. 渠道可多选“支持协议”，并从中指定一个 `protocol` 作为**主协议**。主协议是生产路由实际使用的报文格式、默认路径与鉴权方式；支持协议列表仅记录该渠道能力，不会在请求时盲目轮询或自动猜测。`protocol_config.requestPath` 仍可覆盖主协议默认路径：

   | protocol | 上游路径 | 鉴权 | 网关行为 |
   |---|---|---|---|
   | `openai-completions` | `/v1/chat/completions` | `Authorization: Bearer {apiKey}` | 原始 JSON/SSE 透明转发 |
   | `openai-responses` | `/v1/responses` | `Authorization: Bearer {apiKey}` | Chat Completions 请求转为 Responses，非流式 JSON 和流式文本/函数调用 SSE 转回 Chat Completions |
   | `anthropic-messages` | `/v1/messages` | `x-api-key: {apiKey}` + `anthropic-version` | Chat Completions 请求转为 Anthropic Messages，非流式响应转回 Chat Completions |

   SSE 支持 `openai-completions` 透明透传和 `openai-responses` 文本/函数调用事件增量转换；`anthropic-messages` 携带 `stream=true` 时仍返回 `400 stream_not_supported_for_protocol`。渠道 Base URL 与默认路径直接拼接：若 Base URL 已包含 `/api/v1`，网关会自动去掉默认路径前重复的 `/v1`；自定义路径仍以 `protocol_config.requestPath` 为准。协议覆盖可放到 `protocol_config` JSON，例如 `{"requestPath":"/chat/completions","authHeader":"Authorization","authPrefix":"Bearer ","headers":{"X-Vendor":"value"}}`。
5. 内部 Token 统一维护于 `gateway_token`。字段 `rate_limit_config` 可保存应用级限流 JSON（例如 `{"permitsPerSecond":20,"burst":40}`，当前作为配置预留）；写库后调用 `RouteCacheService.refresh()`，或等待最长 60 秒预热刷新。Redis 中仅保存 Token 的 SHA-256 摘要元数据，不保存 Token 原文。

## 4. 核心实现要点

### SSE 流式无阻塞转发（ProxyService.relayOnce）

```java
try (InputStream in = body.byteStream();
     OutputStream out = response.getOutputStream()) {
    byte[] buffer = new byte[8192];
    int read;
    while ((read = in.read(buffer)) != -1) {
        out.write(buffer, 0, read);
        out.flush();   // 每个 chunk 立即刷回下游 — SSE 实时性的核心
    }
    out.flush();
}
```

- 请求运行在虚拟线程，阻塞读写成本极低；
- `X-Accel-Buffering: no` 通知 Nginx 等中间层不缓冲 SSE；
- 客户端断开时 `call.cancel()` 立即归还 OkHttp 连接，防止连接池泄漏。

### 透明的含义（byte-level）

- 请求体只在控制器里以 `byte[]` 读一次（为取 model/stream），**原文透传**上游，绝不重建业务 JSON；
- 响应体逐字节复制，`Copy-Response-Headers` 剥离 hop-by-hop 头；
- 已验证：直连 Mock 与经网关响应的 SHA256 完全一致（非流式 + SSE 含 UTF-8 中文）。

## 5. 控制台账号与权限

- 登录入口为前端根页面。首次启动会在 `account` 表中创建管理员：用户名 `admin`，密码 `change_me`；生产环境必须通过 `GATEWAY_BOOTSTRAP_ADMIN_PASSWORD` 覆盖初始密码，并设置 `GATEWAY_CONSOLE_SESSION_SECRET`。
- 密码以 PBKDF2-HMAC-SHA256 哈希保存，登录会话为 12 小时签名令牌；禁用账号后会话在下一次请求立即失效。
- 管理员端包含：概览、账号池、模型组、用户、用户组、用户反馈、用量统计、使用排行榜、调用日志、风险复核、更新日志、发信日志、赞助记录、网关设置、系统设置。管理员可在顶部切换至用户端。系统设置中可配置商业广告位与全局招商联系方式。
- 用户端包含：模型广场、API Keys、用量统计、使用排行榜、赞助支持、意见反馈、更新日志、账户设置，并在主内容区右上角与侧边栏底部展示商业广告位；登录页在左侧功能列表下方展示广告位。普通用户无法访问 `/api/admin/**`。
- 用户端“用量统计”默认显示本人全部历史用量，可按 API Key、模型和时间筛选请求量、异常调用、输入/输出/总/缓存 Token 和缓存命中率。模型占比可按调用次数或 Token 用量计算，分母为所选时段和 Key 下所有具名模型的对应总量。选择单个模型后仍保留该模型在全部模型中的占比。已结束的失败请求计入请求量，处理中请求不计入统计。
- 选择“全部时间”时，每日 Token 活跃度展示最近 52 周。其他时间范围按所选区间展示。个人和用户组共享配额始终按当前周期计算。`GET /api/console/usage`、`GET /api/console/usage/models` 和 `GET /api/console/token-activity` 均支持 `range=all|today|24h|week|month|30d|custom`。自定义区间传入 `startDate` 和 `endDate`（`YYYY-MM-DD`，北京时间，含首尾两天，最长两年）。已有数据库可执行 `V37__audit_account_created_index.sql` 加速查询。
- 管理员“用户”页面管理普通 `USER` 账号，新增时必须填写用户名、密码、确认密码和备注；密码最少 8 位，服务端再次校验两次密码一致。
- 用户端 API Key 写入 `gateway_token.account_id`，创建与撤销后立即刷新 Token 缓存；明文 Key 仅在创建响应中返回一次。

### 控制台登录方式与 CAS 2.0

管理员在「系统设置 → 登录方式」中独立开关账号密码、GitHub 和统一认证，至少保留一种。保存后对新登录生效，已签发的会话仍按原有效期使用。关闭账号密码后，登录页保留「管理员登录」入口，仅允许管理员使用密码。

- **升级**　已有数据库在部署新版前执行 `src/main/resources/sql/migration/V36__console_login_methods.sql`。若原先配置了 GitHub OAuth，迁移会保留 GitHub 登录。原“只允许使用 GitHub 登录”规则持续到首次保存新设置。要让已绑定用户也能用密码，同时开启「账号密码」和「GitHub」并保存。新库默认只开启账号密码。
- **GitHub**　在「GitHub Star 准入」中保存公网根地址、OAuth Client ID 和 Client Secret，Star 准入可单独关闭。用户先在「账户设置」中绑定 GitHub，再使用 GitHub 登录。切换为仅 GitHub 登录前，请确保用户已完成绑定。关闭 GitHub 登录会同时关闭基于 GitHub 的会话续期，API Key 的 Star 准入规则保持不变。
- **CAS 2.0**　先确认组织的 CAS 用户名与本地普通账号一一对应。系统从验票成功响应的 `cas:user` 读取用户名，区分大小写，只允许同名、启用的 `USER` 登录。不会自动注册、匹配邮箱或授予管理员权限。

#### 配置 CAS

1. 在 CAS 服务端注册固定回调地址，例如 `https://ai.example.com/api/auth/cas/callback`。请替换为实际域名。登录和验票使用相同的 `service` 地址，无需添加查询参数。认证成功后，CAS 自动追加 `ticket` 参数。
2. 打开「统一认证 · CAS 2.0」，填写 CAS 服务地址（例如 `https://sso.example.com/cas`）和 AiNexus 根地址（例如 `https://ai.example.com`）。后者需与浏览器访问登录页的协议、域名和端口一致。生产环境使用 HTTPS，本机调试允许 `http://localhost` 或 `http://127.0.0.1`。反向代理需转发 `/api/auth/cas/` 下的请求、查询参数和 Cookie。
3. 保存后先保留账号密码，在新浏览器会话中验证统一认证。可以点击登录页的「统一认证登录」，也可以直接访问 `/api/auth/cas/callback`。未传 `ticket` 或值为空白时，网关会跳转到 CAS 的 `/login`。从统一认证门户直接携带 `ticket` 回调时，无需预先访问 AiNexus，网关会直接通过 `/serviceValidate` 验票。验票失败会显示错误，避免反复跳转。网关需能访问该地址并信任其 TLS 证书。验票和账号校验成功后，浏览器需允许本站 Cookie 才能完成会话交接。退出控制台只清除本地登录状态，CAS 服务端会话仍可能有效。

## 6. Admin 管理台

### 后端 Admin API

所有接口前缀为 `/api/admin`，请求必须包含 `Admin-Authorization` Header。默认开发口令是 `change_me`；生产环境必须通过 `GATEWAY_ADMIN_SECRET` 环境变量覆盖，绝不将真实口令写回配置文件或前端源码。

| 资源 | 接口 |
|---|---|
| 概览 | `GET /api/admin/overview?range=today|24h|7d|30d` |
| 渠道 | `GET/POST /api/admin/channels`，`GET/PUT/DELETE /api/admin/channels/{id}`，`PATCH /api/admin/channels/{id}/status`，`POST /api/admin/channels/{id}/test` |
| 模型组 | `GET/POST /api/admin/model-groups`，`PUT/DELETE /api/admin/model-groups/{id}`，`GET /api/admin/model-groups/available-models` |
| 用户组 | `GET/POST /api/admin/user-groups`，`PUT/DELETE /api/admin/user-groups/{id}`，`GET /api/admin/user-groups/available-members`，`GET /api/admin/user-groups/available-model-groups` |
| 用户反馈 | `GET /api/admin/feedback?status=PENDING\|REPLIED`，`PUT /api/admin/feedback/{id}/reply` |
| 商业广告位 | `GET/PUT /api/admin/ads`，公开读取 `GET /api/public/ads` |
| 更新日志 | `GET/POST /api/admin/release-notes`，`PUT/DELETE /api/admin/release-notes/{id}`；用户读取 `GET /api/console/release-notes` |
| 发信日志 | `GET /api/admin/mail/logs?page=&size=&scenario=&status=`（含累计成功/失败计数） |
| Token | `GET/POST /api/admin/tokens`，`PUT/DELETE /api/admin/tokens/{id}`，`PATCH /api/admin/tokens/{id}/status` |
| 用量统计 | `GET /api/admin/usage?user=&provider=&apiType=`，`GET /api/admin/usage/filters` |
| 审计日志 | `GET /api/admin/logs?page=1&size=20&appName=&statusCode=`，`GET /api/admin/logs/{id}` |
| 网关设置 | `GET/PUT /api/admin/gateway-settings` |
| 登录方式 | `GET/PUT /api/admin/login-settings`，登录页通过 `GET /api/auth/login-options` 读取开关 |

- 管理端“概览”通过 ECharts 展示实时活跃用户、流式请求、网关并发和等待队列，列出用户组与上游账号并发及健康状态；按今日、近 24 小时、近 7 天、近 30 天查看 Token/请求/用户总量和并发时间轴。并发历史为本机内存按分钟采样，网关重启后重新积累；用量聚合来自持久化审计日志。
- 管理端“用量统计”支持按用户、供应商和 API 类型筛选，展示请求量、输入/输出/总/缓存 Token，并提供供应商、上游账号、模型组、模型、用户组、用户六个分布维度。V11 后的非流式响应会从上游 `usage` 字段记录真实 Token；流式或上游未返回 usage 时对应输出/缓存 Token 为 0。历史审计记录按原 `prompt_tokens` 回填输入和总 Token。
- 调用日志在 V12 后记录 UUID Request ID、用户/用户组/API Key/模型组快照、供应商和上游账号、请求/上游模型、流式类型、上游端点和协议路径，以及上游状态和时延。`first_token_ms` 记录收到上游响应的时间；SSE 首个事件级精确首字未额外解析。
- 网关设置由 `gateway_runtime_setting` 单例持久化并立即更新运行时快照：接入地址规范为以 `/v1` 结尾；开启协议转换时仅在无可用 `openai-completions` 渠道时回退到 Responses/Anthropic 渠道，原生协议始终优先；全局并发/队列、非流式超时、流式空闲超时和最大报文大小从下一请求起生效。
- 渠道更新后立即调用 `RouteCacheService.refresh()`，无需等待周期刷新。
- Token 明文只在 `POST /api/admin/tokens` 的创建响应中返回一次；列表只返回掩码。
- 渠道 API 将 `channel` 与 `channel_model` 模型绑定作为一个资源返回，支持一个渠道配置多个模型。`supported_protocols` 保存多选协议 JSON，`protocol` 保持为生产主协议；旧数据未设置 `supported_protocols` 时自动回退为主协议。
- 渠道列表不展开模型名，只展示可点击的“已绑定 N 个”标签；点击后在只读弹窗查看对外模型名、上游模型映射和绑定状态。
- 新增/编辑渠道抽屉提供“获取上游模型”：新渠道调用 `POST /api/admin/channels/discover-models` 使用当前表单配置；已保存渠道在 API Key 留空时调用 `POST /api/admin/channels/{id}/discover-models`，由服务器安全使用已保存密钥。两种方式均只返回模型目录，不会回传真实 Key。
- 模型组使用 `model_group` 与 `model_group_model` 关联表，包含名称、从当前可路由模型目录选择的一个或多个模型、备注；删除组时同步清理关联模型，不影响渠道或 `/v1` 路由。
- 用户反馈使用 `user_feedback` 表保存提交人账号与用户名快照、类型（`SUGGESTION`/`BUG`/`PERFORMANCE`/`OTHER`）、内容（2-2000 字符）、可选联系方式和状态（`PENDING`/`REPLIED`）。用户端接口为 `GET/POST /api/console/feedback`，只返回当前账号提交的反馈；管理端可查看全部反馈、按状态筛选并回复。每条反馈保留最近一次管理员回复（回复人、时间、内容），再次回复覆盖旧内容并保持 `REPLIED` 状态，用户端“我的反馈”随即展示。
- 商业广告位在管理端“系统设置 → 商业广告位”配置，写入 `ad_setting`（全局招商联系方式：微信号/QQ/邮箱/二维码图片/跳转链接）与 `ad_slot`（三个广告位）。广告位状态为 `LEASING`（招租中）、`ACTIVE`（已投放）、`CLOSED`（关闭）：招租中展示“广告位招租”与“立即联系”，点击后弹窗展示招商联系方式（`LINK` 类型直接新标签页打开）；已投放展示广告主 Logo、主标题、副标题与行动按钮；`CLOSED` 的广告位不会出现在公开接口中，前端因此不渲染卡片、不留空白。位置为：登录页左侧功能列表下方、用户端主内容区标题右侧、用户端侧边栏用户信息上方。Logo、跳转链接与二维码只接受 `http(s)://` 或 `/` 开头的站内路径，避免写入 `javascript:` 等危险链接；`ACTIVE` 必须填写主标题。
- 广告卡片自适应窗口宽度，不会因为窗口变窄而无声消失：顶部卡片在 1320px 以下收起副标题、1080px 以下进一步压缩为文字 + 按钮，仅在 640px 以下（手机）隐藏；侧边栏卡片在侧栏收起为 64px 图标栏时转为紧凑图块；“招租中”内容与状态无关地始终保留。公开广告接口首次加载失败时会静默重试一次，并在进入用户端且本地无数据时重新拉取，避免部署或后端重启瞬间导致广告位整场会话空白。
- 更新日志由管理员创建、编辑和删除，状态为 `DRAFT`（仅管理员可见）或 `PUBLISHED`（所有已登录用户可见）。首次发布记录发布时间；撤回为草稿时会清空发布时间。用户端按发布时间倒序展示，不开放写操作。
- 广告位展示层刻意使用 `promo-*` 类名与 `aria-label="推广位"`（不用 `ad-*` / `-ad` 命名，卡片上仍然保留可见的“广告”标识以满足广告法要求）：EasyList、AdGuard 等通用广告拦截规则会按 `[class$="-ad"]`、`[class*="ad-"]`、`[aria-label*="ad"]` 一类的 cosmetic filter 直接对广告元素注入 `display:none`，用广告命名会让**已售出的广告位对所有装了拦截器的访客静默消失**。若线上仍反馈“广告位看不到”，先用无痕窗口对比（可排除拦截器），再检查 `GET /api/public/ads` 返回值与元素计算样式。
- 用户组使用 `user_group`、`user_group_member`、`user_group_model_group` 三张表，支持普通用户成员选择、授权模型组、组/单 API Key/成员并发限制及组/成员 Token 配额。配额周期只允许 `DAY`、`WEEK`、`MONTH`、`YEAR`，所有配额或并发值 `0` 表示不限制。用户组还可配置“允许调用时间”时间段（`allow_time_start` / `allow_time_end`，`HH:mm`）。
- 允许调用时间为半小时开放的日时段限制：`start <= now < end` 放行；结束时间不晚于开始时间按跨夜处理（如 `22:00`-`06:00`）；开始与结束相同或两者留空表示全天不限；只有一端填写会被拒绝（`400 invalid_allow_time`）。用户属于多个用户组时按“严格模式”判定：任一组的时间段不覆盖当前时刻即拒绝，未配置时间段的组不约束成员。时段以网关服务器本地时区计算，命中拒绝时返回 `403 user_group_call_time_restricted`，并写入调用日志。管理员控制台和内部服务 Token 不受该限制。
- 普通用户的模型广场、其 API Key 的 `GET /v1/models` 和 `/v1/chat/completions` 均强制只允许该用户所属用户组授权模型组内的当前可路由模型；多组成员资格按模型并集授权。未归属任何用户组或没有模型组授权的普通用户无模型可用，调用未授权模型会返回 `403 model_not_authorized`。管理员控制台和未归属控制台账号的内部服务 Token 保持全模型访问。
- `/v1` 调用链路的模型错误分为三类，网关绝不把“模型不存在”报成鉴权失败（否则调用方客户端会把 403 渲染成“API 密钥无效”）：模型名不在当前可路由目录 → `404 model_not_found`（区分大小写的唯一近似匹配会在 message 里给出 `Did you mean '...'?` 提示）；模型存在但该 API Key 所属用户组未授权 → `403 model_not_authorized`，message 明确写出“API Key 有效，但模型未授权”；模型已注册但渠道全被熔断/不可用 → `503 no_available_channel`。
- 模型发现拒绝回环、私网和链路本地地址，防止管理端被用作 SSRF 探针；本机 Mock 渠道请手工添加模型绑定。
- 渠道列表的“测试”支持一个或多个已绑定模型，可选择非流式或流式短对话；每个模型单独报告可用性、HTTP 状态、完整耗时和回答/错误摘要。流式测试由服务端读取上游 SSE 后汇总返回，并非在页面实时输出。单批最多 20 个模型、最多 4 个并发测试，不进入生产路由、内部 Token 限流、审计日志或熔断计数；Anthropic 流式转换目前不支持。
  **因此“测试通过”不证明完整 `/v1` 链路可用**：测试会使用渠道协议适配，但不会经过生产路由、全局并发队列、渠道并发许可、用户组并发/配额或熔断。判断 DSH/OpenAI SDK 是否可用，仍须用真实 `/v1/chat/completions`（`stream=true`）验证，并在调用日志确认 `stream=1 && status_code=200`。

#### 排障：客户端无响应，且后台看不到调用记录

1. 先看 `request_audit_log` 是否有 `status_code = 0` 的记录：有 → 请求已进入转发链路并卡住（排队/渠道许可/上游），没有 → 请求根本没到网关（域名、端口、`/v1` 路径、API Key、反代 413/504 等）。
2. 检查渠道并发许可是否被扣成 0 且永不过期（Redis）：`GET ainexus:channel:concurrent:v2:<channelId>` 与 `TTL`。值为 0 且 `TTL = -1` 表示许可已泄漏，该渠道上的模型会全部挂起；`DEL` 该键即可复位（重启网关不会复位，`trySetPermits` 对已存在的键不生效）。
3. 检查 `gateway_runtime_setting` 的 `max_concurrent` / `queue_capacity` / `queue_timeout_seconds` 与用户组的 `max_concurrent`：全局 15/队列 3 这种配置在 4 个以上活跃会话时就会批量 `429 rate_limit_exceeded`。队列超时应按调用方的可接受等待时间设置，默认 60 秒。
4. `stream_idle_timeout_seconds = 0` 表示流式永不超时：上游接受连接后不吐数据时，连接和渠道许可会被一直占住。许可会续租以避免突破并发上限，但连接仍会耗用容量；生产建议 120–180 秒。

#### 排障：短请求正常，大请求间歇性 60 秒后 502

上游或中转站通常会在约 30 秒后关闭空闲的 HTTP keep-alive 连接；若网关保留空闲连接的时间更长，可能复用已被对端静默回收的连接，流式请求会在向上游写入约 100KB+ 请求体时阻塞到 60 秒 `writeTimeout`，最终返回 `upstream_io_error`（阶段会显示为等待上游响应，但实际可能卡在请求体写入）。后台渠道测试通常只发送很小的请求，不能覆盖此场景。

`gateway.http-client.pool-keep-alive-seconds` 应配置为小于上游空闲 keep-alive 超时（默认 20 秒）。若仍复现，可先用直连与经网关的相同请求在空闲 40 秒前后做对照，并检查网关到上游之间是否存在独立的连接回收策略。

### Vue 管理台

前端位于 `ui/`，使用 Vue 3 Composition API、TypeScript、Vite、Element Plus 和 Axios：

```powershell
cd ui
pnpm install
pnpm dev
```

打开 `http://127.0.0.1:5173/`。Vite 将 `/api` 代理到 `http://127.0.0.1:8080`，管理员口令保存在浏览器 `sessionStorage` 并由 Axios 拦截器自动写入 `Admin-Authorization` Header。

生产构建：

```powershell
cd ui
pnpm build
```

### 赞助页

`ui/public/sponsor.html` 是一个纯静态的自愿赞助页：不输入金额、不建订单、不读登录态，页面上只有一张微信收款二维码。

1. 把微信收款码图片保存为 `ui/public/sponsor-qr.png`（正方形，PNG）；
2. 开发态访问 `http://127.0.0.1:5173/sponsor.html`；构建后 `dist/sponsor.html` 由 Nginx 直接以 `/sponsor.html` 提供，不经过 Spring Boot；
3. 未放置图片时页面显示占位提示，不会报错。

用户端侧栏的“赞助支持”是与该页同源视觉的站内页面（`ui/src/App.vue` 中的 `user-sponsor` 段落 + `ui/src/sponsor-page.css`），使用同一张 `ui/public/sponsor-qr.png`，站内路径为 `/sponsor-qr.png`；两个页面都不需要新增后端接口。

口径：一次性自愿赞助，不设档位、不订阅、不解锁任何功能，不收集支付信息与账号身份。

## 6. 目录结构

```
src/main/java/com/ainexus/gateway/
├── GatewayApplication.java        # @EnableScheduling @MapperScan
├── auth/InternalAuthInterceptor.java
├── common/  BizException / ErrorResponses / GlobalExceptionHandler
├── config/  GatewayProperties / OkHttpConfig / WebConfig
├── controller/ ChatController        # /v1/chat/completions + /v1/** 兜底
├── entity/  Channel                  # MyBatis-Plus 实体
├── mapper/  ChannelMapper
├── redis/   RedisSupport             # Redisson 降级式连接管理
├── route/   ChannelRoute             # 运行时路由对象(不含日志泄露)
└── service/ InternalAuthService / ChannelService / ProxyService
src/main/resources/
├── application.yml
└── sql/schema.sql
tools/mock-upstream.ps1               # 本地 Mock 上游(SSE)
```

## 7. 已实现 / 规划

**已实现**
- [x] 统一 OpenAI 入口：`POST /v1/chat/completions`（及 `/v1/**` 兜底透传）
- [x] 内部鉴权 Mock：Bearer Key 白名单 / Redis 集合，401/429 统一 OpenAI 错误格式
- [x] 动态路由：model → 渠道（DB + 静态降级），Redis 轮询（RAtomicLong）
- [x] 透明透传：替换 URL/Key、剥离 hop-by-hop 头、字节级一致
- [x] SSE 流式无阻塞转发：逐 chunk flush、X-Accel-Buffering、断连 cancel
- [x] 多渠道容灾：连接失败/5xx/429 自动 failover
- [x] Redis/MySQL 全故障降级运行

**规划（下一阶段）**
- [ ] 渠道健康探测 + 熔断（失败标记摘除/恢复）
- [ ] 限流细化：按内部应用/按 model 的独立配额
- [ ] 请求日志落库（调用量、延迟、状态码）与审计
- [ ] 管理 API：渠道/Key 在线增删改查（无需重启）
- [ ] 非 OpenAI 协议适配层（`protocol=native` 预留）
