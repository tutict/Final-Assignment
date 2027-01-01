# 独立历史数据治理

对应 ADR-007 和现有 Go 对齐计划的 DG 阶段。用户已明确项目未部署，治理目标改为本地环境，取代先前远程前提。实际确认目标为 `127.0.0.1:3306/traffic`，UUID `2c8dfcd7-19c3-11f0-92f2-00155dbf26a5`。连接配置仍须明确指定，不继承业务默认密码。

## 当前工具边界

`project/cmd/data-governance` 独立于业务启动入口，仅提供：

- `inventory`：明确目标的只读 MySQL 盘点，一致性事务，记录实例 UUID、schema/列类型和逐行原值哈希。
- `fingerprint`：对当前账号可见的所有 InnoDB 基础表完整列数据（包含重复行）及 TABLE/VIEW/PROCEDURE/FUNCTION/TRIGGER 的完整 `SHOW CREATE` 字段生成指纹。元数据权限可能隐藏整个对象；必须另用具有完整可见性的账号核对对象数量，不能将有限账号可见范围当作整库完整范围。
- `draft`：由快照生成全部 `needs-evidence` 候选，不计算统一时区偏移或根据当前用户名分配账号。
- `validate`：完全离线核验目标、快照、原值、字段范围、ID和证据文件 SHA；不会证明来源真实性，也不会授权或执行修复。

CLI 没有 DML、DDL、rollback、索引重建或发布命令。本地扩列已在完整备份及独立恢复核验后，使用单独的原属性 SQL 完成；未知来源记录没有被改写。不要用业务 `cmd/app` 或现有 `backup-traffic.ps1` 代替只读盘点：它们会写数据库。

## 运行

在仓库根目录构建：

```powershell
New-Item -ItemType Directory -Force .\artifacts\data-governance-20270101 | Out-Null
Push-Location final_assignment_backend_go
go build -o ..\artifacts\data-governance-20270101\data-governance.exe ./project/cmd/data-governance
Pop-Location
```

本机已有私密环境变量 `DATA_GOVERNANCE_DSN` 存放连接配置；可用 `--dsn-env` 指定另一个已有变量，例如 `MYSQL_DSN`。不要把密码填进聊天、脚本参数或报告。工具不会继承业务默认主机/traffic/root。主机、端口和库名必须与 DSN 完全匹配；远程连接要求校验 TLS，或使用明确指定的本机安全隧道端点。

下列值必须替换为实际指定目标。输出使用新的目录，已存在时拒绝覆盖：

```powershell
$governanceHost = '127.0.0.1'
$governancePort = '3306'
$governanceDatabase = 'traffic'
$governanceRunDirectory = '.\artifacts\data-governance-20270101\local-audit-next'
& .\artifacts\data-governance-20270101\data-governance.exe inventory --host $governanceHost --port $governancePort --database $governanceDatabase --server-uuid 2c8dfcd7-19c3-11f0-92f2-00155dbf26a5 --dsn-env DATA_GOVERNANCE_DSN --out $governanceRunDirectory
```

首次记录目标 server UUID；后续可加 `--server-uuid` 锁定该实例。单表默认上限100000行，超过即失败，不能把截取的样本声称为完整盘点；可在明确范围后调整 `--max-rows`。不支持 MyISAM、无主键或复合主键表时明确失败，不伪称一致快照。

```powershell
& .\artifacts\data-governance-20270101\data-governance.exe draft --snapshot "$governanceRunDirectory\inventory.json" --out "$governanceRunDirectory\plan.json"
& .\artifacts\data-governance-20270101\data-governance.exe validate --snapshot "$governanceRunDirectory\inventory.json" --plan "$governanceRunDirectory\plan.json"
& .\artifacts\data-governance-20270101\data-governance.exe fingerprint --host $governanceHost --port $governancePort --database $governanceDatabase --server-uuid 2c8dfcd7-19c3-11f0-92f2-00155dbf26a5 --out "$governanceRunDirectory\fingerprint.json"
```

`inventory.json` 的 Cells 使用 JSON base64 保留原字节；NULL为null，空串为""。DATETIME不经过Go时区转换，技术TIMESTAMP以明确UTC会话读取；ID为原字符串。`systemTimeZoneRaw` 保留服务器系统时区原字节，非 UTF-8 值以 HEX 展示，不能据乱码推断时区。Windows输出目录移除继承并只授予当前用户，Unix目录0700/文件0600。不要公开原值快照；单独 fingerprint 输出也应放进已限制权限的目录。

## 清单核验

候选记录绑定 `table + rowId + column + rowSha256` 及快照目标/哈希。改变原值或目标、重复记录、错误列类型、技术时间作为墙钟、非规范账号ID、现有账号归属冲突、把业务账本变为普通progress，均被拒绝。

`proposed` 必须有精确后值/账号ID、可信原始材料文件SHA、来源类别、记录键、说明与审查者；不能使用 `current-username` 或固定8小时假设。文件SHA只证明内容相同，不证明材料是谁生成或授权对象是谁。即使结构核验通过，`readyForExecution` 和 `evidenceAuthenticityVerified` 仍为false，必须继续做独立语义来源与备份恢复核验。

来源 URL 与命令标记矛盾时生成 `progress-conflict`，受保护但来源未知时生成 `protected-origin`；两类均保持待核验并禁止通过清单改为可编辑progress。生成、汇总与校验共用根据原记录计算的类别，修改清单Kind不能解除冲突。支付和申诉分别匹配明确路由形状；`/api/payments_fake`、无ID的/status或/reviews，以及混用支付/reviews、申诉/status都属于未知来源，会进入候选。用户填写的Title不作为来源依据。

DATE、TIMESTAMP、RAG retry/lease及技术创建时间不得统一加减时区。历史无账号反馈、无可靠来源的USER ACL和未知progress来源保持待确认；不得按现用户名或当前司机关联自动恢复历史访问。

定向快照不是完整数据库备份。正式变更需要同一实例/库的完整备份、文件SHA、独立恢复、逐行前像及关联完整性；RAG还需源、chunks/tasks和ES索引/别名的一致恢复与实际检索。回滚应按精确前/后像条件，不能用反向固定偏移代替。

## 本轮验证

本地报告见 `artifacts/data-governance-20270101/LOCAL-REPORT.md`。最终相关工具组合18项通过、0失败、0跳过，按名称使用最后的 DDL 测试替换早期夹具失败；没有声称单次全包全绿。指纹比较脚本3项通过，vet/build退出0。原580项业务检查未失效，没有重复执行。

最终目标盘点17个治理相关表；完整指纹26个基础表和38个DDL对象，另核对两端事件均0及数据库默认字符集/排序规则。完整备份15,883,690字节，独立 MySQL8.4 副本恢复全部数据一致。副本与原 MySQL8.0 的差异仅为显式原 utf8mb4 显示、引号外 CRLF/LF、重新创建的 trigger Created 元数据；其余完整定义字段精确比较。

`verify-local-fingerprint.cjs` 是只读证据对比器，不执行SQL；renderer等价规则限此次实测DDL/SQL mode，不能泛化为任意SQL解析器。对本地扩列只接受指定列宽变化及该列原utf8mb4的显式显示，其他列/对象不得正规化。运行前后仍须核对原属性和独立scope。

本地 `rejection_reason` 已为500字符，原中文注释、NULL/default、charset/collation保留，26表完整列数据均未改变。私密目录 `artifacts/data-governance-20270101/local-traffic-20270101/` 保留原始备份、精确rollback SQL与前后像；不要重复执行扩列或伪造迁移版本。严格回退遇500汉字/1500字节拒绝且保留原文，证明来自隔离副本。

1934个业务DATETIME、101个DATE、11个反馈归属、3个USER RAG及1695个progress来源候选仍待可信来源核验，共3744项，均未proposed。候选不等于错误；43个手工RAG材料的内容完整性已核验，但不证明私有归属或旧版本来源。没有本地ES服务，未改写RAG或索引。整体历史治理仍为Partially Completed；本地扩列、盘点和恢复验证完成。
