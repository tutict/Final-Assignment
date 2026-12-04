# Quarkus 方案 A 实施与迁移说明

日期：2026-12-02。状态：方案 A 的实施及本地交付验收完成。一次独立四轴 review 提出的两项 Important 已由作者通过 RED→GREEN 回归修复；两项 Minor 延期并披露。源码保持未提交，未推送、未部署、未迁移业务库。

更新：用户随后要求“独立四轴 review 后，没问题再提交推送过 CI”，已授权新的独立发布前 review、必要修复、提交推送与 CI。原延期 R3/R4 已修复，发布候选的新鲜 `test classes quarkusBuild` 成功：69 suite、312 测试、311 通过、1 原禁用、0 失败/错误（`release-candidate-test-build.txt`、`release-candidate-results/`）。新的独立结论及实际提交/CI 结果尚待本步骤完成；以下第一次 review/本地交付记录保留为历史证据。

这是随源码提交的发布前快照。后续实际 Git SHA、PR、CI 运行及结果保存在既有执行记录和根 CHECKPOINT.md；下文“未提交/未触发”均指对应快照，不把未执行的远端验证记作通过。

批准设计及分步计划位于同目录树的 specs/plans，实际命令与故障记录在 `artifacts/quarkus-hardening-2026-12-01/progress.md`。本轮保持 Java、Quarkus、MyBatis 和其他依赖版本，不修改其他后端或前端。

## 结果与兼容

- USER 查询及创建支付仅限本人驾驶员，通用管理支付角色保持不变；Inactive 账号不能登录或刷新，角色数据库故障返回 503，HTTP/WS 共用账号限流，HTTP 额外限制 IP。
- 原 41 个 keyed CRUD 执行函数、工作流及注册统一使用持久领取与业务事务；成功标记和业务写入一起提交。指纹在错误、超时及重放之前比较；旧 owner 不能完成或失败替代请求；外部 reserve/mark action 与退休 helper 已移除。
- 普通进度按服务器的 `record_kind=GENERAL` 分类。保留 Flutter 的标题、状态、说明和既有别名字段；客户端时间、ID 和 username 视为兼容性只读元数据，由服务器决定生成时间及创建者。拒绝操作 businessType 和账本 owner/kind/generation/fingerprint 字段。原创建指纹不会被编辑说明覆盖；LEGACY/LEDGER 不可通过普通 CRUD 改删。
- 工作流计算与 SQL 更新使用原状态及版本；支付只增一次版本。申诉使用 `quarkus_edit_version`，保留管理员原有手工状态编辑权限。携带旧版本的编辑冲突；旧客户端未提供版本时，事务内读取当前版本并按该快照更新，不能宣称其具有离线旧页面检测能力。
- 21 个受影响服务的可变实体缓存（包含共用同一缓存的其他键读取）改为读库；其他缓存和 blacklist 保留。提交回调采用明确的 registry 依赖，不能把 registry 故障当成无事务。
- RAG 统一 owner/lease/generation，领取、成功、失败、重排及两条删除路径均验证持久状态。title/route/sourceField/ACL 等实际索引字段变化会分配新代次；同一内容及模型的重复索引保留 active claim。INDEX/DELETE 使用外部版本，INDEX 相同代次只接受相同操作哈希；写入及检索使用别名。命中必须满足当前 DB 代次、文档身份、EMBEDDED/READY 和 ACL；删除墓碑过期后旧 INDEX 仍不能变成可见结果。
- 全量重排采用 ID 分页和开始时的上界，`limit` 控制每页大小；原方法只重排首批。大知识库的全量重排可能比旧的首批操作耗时更长，页内内存有界。

## 已观察的验证

原基线 228 通过、1 个原禁用；18 个诊断断言复现 Q01–Q14。各阶段保存 RED→GREEN 证据。修复后的新鲜完整命令 `gradlew.bat --offline --console=plain test classes quarkusBuild` 退出 0，`BUILD SUCCESSFUL in 1m 2s`；68 个 suite、310 个测试、309 通过、1 个原禁用、0 失败/错误。日志为 `post-review-test-build.txt`，XML 为 `post-review-results/`，逐例索引为 `post-review-acceptance-evidence.json`。

真实测试包含 Quarkus/CDI/MyBatis/JDBC 同一物理连接及回滚、HTTP/WS 权限与共享配额、两个并发账本重试/worker、终态失败回滚、普通进度隔离、工作流快照、四项迁移/回滚及真实 ES 8.11 版本/别名/墓碑过期行为。缓存 Redis 指向不可用端口而 named blacklist 正常时，实体读取和登录仍成功；最新 200 次读对应 201 次 MySQL SELECT，实测 p50 1.0525 ms、p95 1.8545 ms，保存在 `post-review-authoritative-read-measurement.json`。这是隔离本机样本，不能替代生产容量数据。

集成类必须提供 `QUARKUS_HARDENING_MYSQL_URL/USER/PASSWORD`。普通 CI 未提供这些变量会跳过这些类，本轮没有推送触发 Quarkus CI。原禁用完整应用测试仍保留；原 GraalPy 网页搜索 venv 缺失，本轮未验证 AI 网页搜索。

## 迁移顺序与回滚

所有 SQL 均为待运维审阅的源码；本轮只在新建随机测试数据库执行。

1. 停止旧 Quarkus 及其他共享表/索引写者，备份数据，检查实际账号关联、支付 version 及原 RAG schema 前置条件。原共享 traffic schema 的 unsigned ID 与旧 Go 000001 signed FK 不兼容；本轮不修改该旧脚本，测试使用匹配 unsigned 类型的既有前置列。
2. 运行 Quarkus `000001_ledger_claims.up.sql`。历史行默认 LEGACY，不能自动认领或洗成可编辑进度。稳定配置 `ledger.fingerprint-secret`；未配置时使用原 JWT secret，密钥改变会使旧 key 的指纹不匹配。
3. 运行 `000002_payment_workflow_status.up.sql`：保留全部旧枚举和原默认值，添加工作流枚举。Pending 在工作流按 Unpaid 计算，Success 按 Paid 计算，其余旧终态拒绝工作流事件。
4. 已具备原 RAG 表后运行 `000003_rag_shared_protocol.up.sql`（支持 DELIMITER 的 MySQL 客户端）。与 Go 000005 完整共存时只验证并复用；全部缺失时创建同名同类型字段与计数器；部分存在、类型不兼容、`lease_until` 不允许 NULL、计数器缺失或回退时失败，须人工调查。程序启动只预检，不自动 DDL。
5. 运行 `000004_appeal_edit_version.up.sql`，启动升级后的 Quarkus；只运行采用协议的写者。索引迁移/清空后执行全量重排并等待任务完成，再验收检索。

回滚前先停止升级写者。000004 下行只移除 Quarkus 编辑版本；000003 下行保留共享列和单调计数器；000002 使用严格模式，有工作流专用状态时拒绝有损回滚，须人工审阅转换而不能静默截断；000001 下行只移除 Quarkus 新列，不动已有 Go 字段或业务行。回滚源码不等于已部署旧写者能继续安全混合运行。

## LEGACY 分类候选

先只读检查列：`information_schema.columns` 中 `sys_request_history` 的 owner/generation 类列，再按实际已部署运行时检查这些列及 key 历史。候选至少应满足：原始请求来自普通进度、无任一 owner/代次标记、没有操作账本来源。`business_type=GENERAL`、业务行存在或 request_params=DONE 都不能单独证明来源。

可读候选查询（还不是分类授权）：

```sql
SELECT id, idempotency_key, request_method, request_url, business_type,
       business_status, user_id, created_at, request_params,
       quarkus_generation, quarkus_owner
FROM sys_request_history
WHERE record_kind='LEGACY' AND deleted_at IS NULL
  AND request_url LIKE '/api/progress%'
ORDER BY id;
```

在独立迁移确认中逐个核对候选 ID、创建者及所有已部署运行时列，再决定分类；本轮未执行分类。无法证明的历史记录继续只读。

## 交付边界

独立设计 review 已通过。唯一一次独立最终产品 review 保留原始结论“changes required”，见 `artifacts/quarkus-hardening-2026-12-01/final-review.md`。作者修复后的验收记录位于 `post-review-acceptance.md`；未进行第二次独立复审，不能把作者回归验收写成独立 review 全通过。

| 轴 | 独立冻结候选结论 | 作者修复后验收 |
| --- | --- | --- |
| Spec | Changes required | Important 已修复；两项 Minor 延期披露 |
| Standards | Pass | 原有范围、依赖、迁移和隔离规范继续满足 |
| Implementation Quality | Changes required | NULL 兼容校验及共有写入分类已修复；保留 Minor |
| Verification & Evidence | Changes required | 两项 Important 的真实回归 RED→GREEN，完整 310 测试及构建通过；保留原禁用及明确范围限制 |

R1：`RagLeaseSchemaIntegrationTest.nonNullableLeasesAreRejectedWithoutRepairingTheSchemaOrCounter` 证明运行时和 000003 均拒绝非空租约列、拒绝时不改列/计数器，恢复 nullable 后通过。R2：`LedgerControllersIntegrationTest.registrationRoleFailureCannotLeaveAnAccount` 要求角色业务 SQL 故障返回 503、无账号/角色残留、账本 FAILED；恢复后同 key 成功且重放 208。另有重复注册/修改请求 409 兼容例。两项 RED 在 `review-important-red.txt`，8 个 focused GREEN 在 `review-important-green.txt`，对应 XML 均已归档。

延期 Minor：R3，空白登录凭据仍返回依赖不可用提示而非输入/凭据提示，不会签发凭据。R4，同代次 INDEX 身份冲突仍归类为失去领取，仍持有任务时要等至少 120 秒租约过期后恢复，未及时记录协议错误；数据库可见性保护继续生效。

本任务三个隔离容器及专用匿名卷已清理，其他 15 个容器 ID 保持不变，Docker Desktop 保留。证据在 `resource-cleanup.txt`、`resource-close-verified.json` 和前后容器清单。全部源码、测试、SQL、文档及诊断证据保留；分支 `codex/quarkus-backend-hardening`，HEAD `782df19e71495992b03fe943ea4b8827127def69`，未提交。

本轮实现不提供 Go/Spring/旧 Java 混合写同一 key、业务或索引的保证；Kafka 出站仍为提交后 best-effort，未引入 outbox。未验证 live AI provider、生产吞吐量或 GraalVM native 可执行文件。原 Go 000001 的 signed FK 与 unsigned schema 不兼容，未修改该迁移，未将其记作通过；本任务隔离 fixture 明确建立其所需原有列。普通 CI 未设置隔离环境会跳过集成类，本轮未触发 Quarkus CI。

## 新增发布候选与 CI 验证配置

R3：共有登录参数验证采用 IllegalArgumentException，HTTP 将输入错误映射为 400；空白用户名/密码没有 token，也没有依赖不可用提示，真正角色 SQL 故障仍为 503。R4：INDEX 无法确认同代次相同操作身份时保留 ElasticsearchException，工作器立即保存仍持有的 FAILED、清空 owner/lease，后续重试使用新代次成功；真正失去领取仍由数据库边界保护。真实回归日志 `release-minors-red.txt` 包含原 503/400 和 RUNNING/FAILED 失败，`release-minors-green.txt` 的 10 个用例全部通过。旧 next_retry_at 的秒精度通过实际 SQL 资格轮询验证，不假定零延迟具有毫秒精度。

CI 的 Quarkus job 新增与本地隔离测试相同的 MySQL/Redis/ES 端口、显式环境变量和 quarkusBuild。`scripts/check-quarkus-test-evidence.py` 要求 16 个必需集成 suite 存在、用例实际执行；任何失败或额外跳过均拒绝，仅保留原 `generateTestToken()` 禁用。XML 始终上传为 `quarkus-test-results`。配置通过官方 actionlint 的 GitHub Actions 语法检查；外部 shellcheck/pyflakes 未提供。有效 XML、缺失必需 suite、用例跳过和失败四种实际输入用于证据检查器验证。

当前源码仍未提交；feature 分支将通过面向 main 的 PR 触发现有 CI，CI 结果将另行记录，不把本地测试冒充远端通过。业务部署/迁移及 main 合并没有授权。

## 独立发布 review 修复快照

新的独立报告 `release-four-axis-review.md` 检查全部 138 项文件，提出 3 Important、1 Minor；Standards 通过，其他三轴要求修改。修复后复验的独立结论将独立保存在 `release-four-axis-rereview.md`，不覆盖原报告。

- R5：恢复 keyed 违法 PUT 的原 Kafka update 命令，经同一账本业务回调注册提交后发布。真实 HTTP/JTA 测试在新连接看到业务和 SUCCESS 已提交时才记录发送；重放和终态失败回滚不发送，出站故障不改已提交 SUCCESS。不恢复旧 unowned helper，也不新增 outbox。
- R6：测量测试明确创建输出父目录。在完全不含 artifacts 的源码副本中先复现 NoSuchFileException，再执行修复后的全量构建成功；不会依赖操作者工作区里已有证据目录。
- R7：Quarkus 从仅受信任的 loopback NetWorkHandler 接受 X-Forwarded-*，普通直接 peer 不受信任。现有 CORS 和 proxy 配置合并到同一 http 节点；NetWorkHandler 剥离客户端的 Forwarded/X-Forwarded-*，仅设置真实 peer 和协议。真实 socket 绑定两个外部 IP 验证独立 40 次配额，伪造地址/协议及直接访问均不能绕过。其他部署必须显式配置其受信任代理；未提供多级代理部署保证。
- R8：空注册请求在领取之前返回 400，无账号或账本写入。审计修复：共有登录方法由 HTTP 传入服务器识别的 peer，WS 缺少 peer 时明确记录 unknown；无效凭据不再因漏填必需 login_ip 而返回 503，实际 SQL 故障仍为依赖失败。

最终修复的全新源码副本逐文件匹配当前候选，包含未修改的 Spring 路由夹具，运行前没有 artifacts。`release-fixed-fresh-test-build.txt` 退出 0，BUILD SUCCESSFUL in 2m 1s，12 个 task 实际执行；`release-fixed-results/` 为 71 suite、319 测试、318 通过、1 原禁用、0 失败/错误。`release-fixed-evidence.json` 保存逐例状态；CI 门禁核对全部 18 个必需集成 suite 执行。测量样本 200 次读/201 SELECT，p50 1.3219 ms、p95 2.0478 ms，只是本机成本样本。

上述修复保留真实依赖分类、角色/输入兼容、配额容量和原业务 API。发布前仍需独立复验 clean gate，再提交推送并观察远端 CI；此快照没有声称远端 CI 已通过。
