# Go 后端方案 A 实施报告

2026-12-01。用户已批准方案 A，本次交付为代码、迁移、回归测试和文档。G01–G14 的实施与所要求的本地验收完成。初次本地交付时，工作保留在 `main` 的未提交差异中，基准 HEAD 为 `5dc5104d0bdd619f320bed98de1d4c30aff8ff08`，没有提交、推送、部署或执行真实业务库迁移。用户随后明确授权提交、推送并跟进 CI；本文的本地验收结果保持为此前证据，提交及远端 CI 结果由既有执行记录补充。

## 交付与验收对应关系

| 问题 | 交付行为 | 实际验证 |
| --- | --- | --- |
| G01 支付授权 | 通用支付入口限制财务管理角色；driver 入口验证本人及罚款归属 | 普通 USER 被拒、FINANCE/ADMIN/SUPER_ADMIN 正向路径、跨 driver 罚款拒绝 |
| G02 停用账号刷新 | 刷新重新检查账号状态及角色依赖 | Disabled 无新令牌；依赖错误明确返回 503 |
| G03 刷新事务 | 旧令牌撤销与新令牌插入使用同一 tx | 真实 MySQL 提交失败回滚、并发刷新仅一胜者 |
| G04 登出失败 | 撤销错误传递至 HTTP；仍尽可能撤销 access token | 撤销失败不假成功，凭据/依赖错误分类 |
| G05 重试竞争 | Acquire 绑定 key、代次、owner、指纹和操作；终态也验证所有权 | FAILED 重试单胜者、旧 claim 无法完成替代 claim、作用域冲突 |
| G06 原子完成 | 业务写入与账本 SUCCESS 同事务；对账不推断业务成功 | 完成失败回滚业务；releasingTx 无二次借池；历史不确定记录不重放 |
| G07 工作流覆盖 | 状态更新检查读取状态及可用版本；普通申诉 PUT 同样检查 | 工作流竞争、普通 PUT 与 APPROVE 交叉竞争、reason 指纹 |
| G08 日期兼容 | 按实际模型/DTO 的根时间字段处理，覆盖既有别名 | 日期密码、嵌套自由 JSON、键及大整数保留；本地时间继续接受 |
| G09 登录串行与状态增长 | handler 前释放限流锁；桶及认证失败状态有容量/过期回收 | 不同登录并发进入；活动锁保留、过期状态回收、固定长度账号键 |
| G10 RAG 错误误分类 | 真实 not-found 才按缺失处理；临时故障有限重试 | 临时读取失败仍可重试；写入失败不形成永久 RUNNING |
| G11 RAG 领取与恢复 | 持久租约、代次计数器及终态校验；INDEX/DELETE 都带代次 | MySQL 双领取单胜者、重启接管、requeue 失效、实际 ES 拒绝旧 INDEX/DELETE |
| G12 进程内幂等消耗 | 所有 shared 写者统一使用持久账本事务 | shared/admin 回归及服务全包；成功重放保留既有 HTTP 冲突契约 |
| G13 支付账本遗漏 | 支付状态修改及正确账本终态同事务 | 状态完成账本、完成失败不提交业务 |
| G14 请求资源边界 | 读取前限大小、明确读取错误；header/read/idle timeout | 固定/chunked 超限 413、读取失败、multipart 限额余量、慢请求与持续 SSE |

## 最终验证证据

测试运行在独立 MySQL 8.0.41（127.0.0.1:13306）及 Elasticsearch 8.11.0（127.0.0.1:19200）。每个 MySQL 用例创建并清理随机 `go_hardening_test_*` 数据库；没有 `traffic` fallback。

| 检查 | 观察结果 | 证据 |
| --- | --- | --- |
| `go test -json -mod=readonly -count=1 -timeout=120s ./...` | 27 测试包通过；294 顶层测试通过；470 含子测试的通过事件；0 失败 | `full-tests.jsonl`，终端会话 4129 |
| `go vet -mod=readonly ./...` | 补齐上传测试后再次运行，退出码 0，无诊断 | `vet.txt`，最终终端观察 |
| Gin / go-zero 编译 | 两项退出码均为 0 | `go-backend.exe`、`gozero-api.exe`，终端会话 57524 |
| `go test -race` 重点 7 包 | auth/admin/appeal/statemachine/reliability/repo/rag 均通过，退出码 0 | `race-tests.txt`，终端会话 15933 |
| Docker 真实 RAG 链路 | `TestRuntimeLiveElasticsearchMySQL` 通过，退出码 0；用例自身清理测试容器 | `runtime-live.txt`，终端会话 16764 |
| 迁移前向/回滚 | 000004→000005 up、000005→000004 down 成功；7 个新增字段/计数器符合预期，旧数据保留，随机测试库已删除 | `migration-roundtrip.txt`、`verify-migrations.ps1` |
| 上传边界 | 8 MiB 文件含 multipart 余量正常解析；固定/chunked 的 8 MiB+1 文件被解析器拒绝；其他路由保持 1 MiB 限额 | `upload-boundary.txt`，随后全量通过 |
| 差异检查 | `git -c core.safecrlf=false diff --check` 通过 | 最终终端观察及执行记录 |
| 临时资源清理 | 本次 MySQL 进程已退出、ES 测试容器已移除；Docker Desktop 引擎仍可用 | `cleanup.txt` |

证据目录：`C:\Users\tutic\IdeaProjects\Final-Assignment\artifacts\backend-hardening-2026-12-01`。该目录被 Git 忽略，需单独保留。最终文件 SHA-256 清单为同目录 `delivery-files.csv`。

全量运行的两个 Baidu 子用例 `simple_query`、`english_query` 按原有外网开关跳过，未记为通过。Baidu 外网搜索可用性仍未验证；它未被本次改造修改，也不是 G01–G14 的验收要求。全量中的 RAG live 用例默认跳过，随后开启 `RAG_LIVE_TESTS=1` 单独真实运行并通过。18 个没有测试文件的包不计入“27 测试包通过”。

## 独立评审与修复

一次可用的只读最终评审发现 4 项 Important、2 项 Minor、0 Critical。首个 reviewer 因 429 未能执行；随后 `go_final_review_available` 完成评审，未修改产品或运行数据库。

| 发现 | 处置与验证 |
| --- | --- |
| 普通申诉 PUT 覆盖工作流终态 | 条件更新；`TestOrdinaryAppealUpdateCannotUndoWorkflowApproval` 失败→通过 |
| shared 成功重放变成 HTTP 500 | driver/vehicle 使用账本类型错误映射；`TestSharedDriverReplayPreservesConflictStatus` 失败→通过 |
| 日期 schema 漏别名和 review DTO | 补齐实际路由/DTO；`TestLocalTimeSchemasCoverExistingAliases` 失败→通过 |
| 延迟 ES DELETE 删除重建向量 | 持久删除代次和 external 版本条件；`TestLiveDelayedDeleteDoesNotRemoveRecreatedGeneration` 在真实 ES 失败→通过 |
| chunk 条件写零行仍返回成功（原 Minor） | 按数据一致性影响提升为 Important；重新核对代次；`TestChunkUpsertReportsGenerationChangedAfterRead` 失败→通过 |
| Reset API 绕过领取规则（原 Minor） | 按“所有 Reset 入口遵守规则”的明确规格提升处理；删除无生产调用者的旧 API；全包编译、Requeue 失效回归及无旧引用检查通过 |

行为回归红灯保存在 `review-fixes-red.txt`、`delete-fence-red.txt`；修复后包结果为 `review-fixes-green.txt`，随后全量、race 和实际 RAG 链路再次通过。最终证据核对另补充上传边界验收测试，未改变产品实现；该测试直接观察现有契约，没有声称新增红灯修复。补测后全量和 vet 再次通过。依照执行技能，只做一次修复后测试验证，没有重复派发评审。没有遗留待处理 Minor。

最终四轴验收由实施负责人结合独立评审及修复证据分别判断：Spec 通过（G01–G14 覆盖）；Standards 通过（范围、既有框架及授权边界）；Implementation Quality 通过（shared 复用账本、tx 明确、移除绕过入口）；Verification & Evidence 通过并披露外网/生产环境边界。该结论不声称 reviewer 曾再次独立审查修复后的差异。

## 执行取舍和保证范围

1. 按既有授权，在当前工作区保留修改，不创建工作树或提交。成本：没有独立分支隔离，后续提交前需检查混有用户工作。
2. 使用原生 PowerShell 与被忽略的执行记录承接多步进度，不运行依赖提交的技能辅助脚本。成本：Git 历史不保存这些实验记录，需单独保留证据。
3. 对 generation=0 的历史 PROCESSING/FAILED 不确定记录不自动重试，不根据业务记录存在推断成功。成本：历史条目需要人工核对真实业务效果。
4. reviewer 原 Minor 按真实数据一致性影响和明确 Reset 规格提升处理。成本：内部 store/删除接口变化，所有本仓库实现已通过编译和回归；仓库外消费者未验证。
5. reviewer 未判断的 Java/其他运行时混合写入不扩展为 Go 保证。成本：部署时必须停止旧写者，或另行协调它们的 owner/代次协议。
6. reviewer 未判断的生产部署和既有索引效果留给部署验收。成本：本地通过不代表生产 schema/配置或索引已升级。
7. reviewer 未判断的 Baidu 外网搜索保留为未验证项。成本：真实外网抓取可用性未知，需要时按既有开关单独复验。

MySQL 与 access blacklist 没有分布式原子提交；Kafka 保留提交后的 best-effort 发布，本次不增加 Outbox。不为这些既有契约宣称更强保证。

## 使用与交付状态

部署前必须按 [迁移与回滚说明](../../../final_assignment_backend_go/database/migrations/GO_HARDENING_2026_12_01.md) 停旧写者，应用 000004 和所使用 RAG 的 000005，再启动新服务；已有向量索引需执行说明中的迁移/别名切换和重新嵌入。回滚顺序相反，处理代次重置必须配合重建索引。

本次本地实施交付完成；部署及真实业务库迁移未授权、未执行。临时 MySQL 与任务 ES 容器在验证后清理，Docker Desktop、用户其他服务和证据文件保留。2026-12-01 的新增授权允许本次改造提交、推送和远端 CI 验证；部署阶段仍须单独授权并按迁移说明验收。
