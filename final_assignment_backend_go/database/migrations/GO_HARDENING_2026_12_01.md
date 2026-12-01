# Go 后端改造：迁移、验证与回滚

适用改造：`docs/superpowers/specs/2026-12-01-go-backend-hardening-design.md` 中的方案 A、G01–G14。代码和迁移文件已经准备，本次没有修改真实业务数据库或部署服务。

## 上线前顺序

1. 停止旧 Go 写入进程及 RAG worker；确认没有旧 worker 向同一个 ES 写别名继续写入。备份数据库和索引，记录当前别名指向。
2. 确认 `sys_request_history.idempotency_key` 有唯一索引，业务表与账本均为 InnoDB。对当前数据库执行只读 schema 检查；不通过时先完成兼容评估。
3. 应用 `000004_go_ledger_claims.up.sql`。新列缺省为 generation=0、owner 为空，历史记录保持原样。
4. 使用 RAG 时应用 `000005_rag_processing_lease.up.sql`。`rag_processing_counter` 是持久处理代次来源，不能因删除文档、清空任务或重启而重置。
5. 启动升级后的 Go 服务。已有 RAG 表缺少新领取字段时初始化会报告需要 000005，不能依靠 AutoMigrate 静默升级。全新数据库在明确启用 AutoMigrate 时可创建初始表。
6. 对已有向量索引，使用现有 `/api/rag/admin/index/migrate` 准备新的物理索引，切换写别名并重新排队、运行 embedding。旧索引内部版本不等价于新处理代次，不应直接把 generation=1 写到旧文档上。
7. 验证登录/刷新/登出、本人支付、财务管理、幂等重放、工作流冲突、RAG 查询与任务状态，再放行正常流量。

迁移操作需要部署环境自己的授权；本次只在独立测试数据库验证 SQL。

## 行为变化

- 支付通用 CRUD/搜索仅允许 SUPER_ADMIN、ADMIN、FINANCE。driver 入口仍允许 USER 访问本人，并验证罚款归属。
- 停用账号不能刷新；刷新签发和旧令牌撤销在一个 MySQL 事务。撤销失败不返回假成功；依赖失败与无效凭据分别返回 503/401。
- MySQL 与 access-token blacklist 的撤销不是分布式原子事务：数据库失败时仍尽可能撤销当前 access token，并明确返回失败。
- 新 Go 账本绑定 key、代次、owner、payload 和操作；业务修改与账本 SUCCESS 共用事务。失败原因不再覆盖原始指纹。
- 历史 generation=0 的不确定 PROCESSING/FAILED 记录不自动重放。必须核对真实业务效果；不能仅因业务 ID 存在就认定状态更新已经成功，也不能在不确定时换 key 再次执行。
- 工作流更新校验读取的原状态及可用更新时间；冲突请求不再无条件覆盖另一请求。
- 日期兼容仅处理对应模型声明的根时间字段；密码、JSON 键、自由内容和大整数保留。普通请求上限 1 MiB；multipart 上传保留文件 parser 的限制与余量。
- 登录限流不持锁调用 handler；账号/IP 桶有容量和过期回收。认证失败状态按既有 15 分钟锁定窗口回收、保存固定长度账号键，容量满时拒绝继续增加新状态。
- RAG 通过数据库领取与过期租约恢复；真实 not-found 才采用缺失/poison 策略，临时数据库错误保留有限重试。人工 requeue 使旧 owner/代次失效，ES 拒绝旧代次覆盖新结果。数据库树删除还取得单独删除代次；延迟的 ES DELETE 不会删除更高代次的重建结果。
- Kafka 仍保持业务提交后 best-effort 发布和失败计数；本次不提供 Outbox 的不丢事件保证。

## 混合运行时边界

新增列不要求旧 ORM 读取它们，但旧 Spring/Quarkus/其他进程的无条件账本或 ES 写入不参与新 owner/代次协议。不能把 Go 单一升级写者的并发保证扩展成混合旧写者保证。若需要同时写同一账本或同一向量 ID，必须另行协调那些运行时并验证；本次没有修改 Java 后端。

## 本地复验

测试数据库工具只接受显式 `GO_TEST_MYSQL_DSN`，每个用例创建并清理 `go_hardening_test_<随机值>`；不会 fallback 到 `traffic`。

复验前需准备独立测试 MySQL/Elasticsearch，并将下面地址改为该实例的地址。本次 13306/19200 临时实例已经在验收后停止；Docker Desktop 保持运行。

```powershell
cd final_assignment_backend_go
$env:GOCACHE = "$PWD\.gocache"
$env:GOMODCACHE = "$PWD\.gomodcache"
$env:GO_TEST_MYSQL_DSN = 'root@tcp(127.0.0.1:13306)/?parseTime=true'
$env:GO_TEST_ES_URL = 'http://127.0.0.1:19200'
go test -mod=readonly -count=1 -timeout=120s ./...
go vet -mod=readonly ./...
go test -race -mod=readonly -count=1 ./project/internal/service/auth ./project/internal/service/statemachine ./project/internal/reliability ./project/internal/repo ./project/internal/service/rag
$env:RAG_LIVE_TESTS = '1'
go test -mod=readonly -run '^TestRuntimeLiveElasticsearchMySQL$' -count=1 -timeout=180s ./project/internal/gozero/rag
```

最后一项使用 Docker 测试容器；两项外部 Baidu 搜索子用例可能因外部网络而跳过，应单独记录，不能记作通过。

## 回滚

先停止升级后的所有写者和 RAG worker，再恢复旧二进制及已记录的索引别名。确认没有新写者运行后，依次执行 000005、000004 的 down 文件。保留数据库/索引备份和旧索引；不要为清理而删除仍用于回滚的索引。

恢复或重置处理代次计数器后，必须同时重新建立相应向量索引，不能让旧的高版本向量与低代次写者继续共用别名。回滚会恢复旧实现的已知缺陷，并不证明那些缺陷已消失。

执行证据：仓库根 `artifacts/backend-hardening-2026-12-01/` 中的全量 JSON 测试日志、竞态日志、真实 RAG 链路日志、SQL 回滚与并发回归结果。最终交付结果见 `docs/superpowers/reports/2026-12-01-go-backend-hardening-report.md`。
