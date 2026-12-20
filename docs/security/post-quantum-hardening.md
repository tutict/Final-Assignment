# 后量子密码加固

日期：2026-12-20。模式：Lightweight；单一执行者顺序处理四后端的独立密码实现，没有并行交付或部署义务。密码配置和令牌可用性风险较高，采用真实密码运算、异常输入、重启兼容和 TLS 握手验证。

## 目标与计划

保持已有 ML-KEM-768 + AES-256-GCM 密文格式和 ML-DSA-65 JWT 格式；修复配置失败、错误参数、异常密文和临时密钥的边界，增加可选的混合后量子 TLS 入口。

1. 核对密码实现、依赖和现有测试，记录基线。
2. 修复四后端密钥加载、密文长度和密钥配对校验；提供持久密钥强制模式。
3. 增加 TLS 1.3 / X25519MLKEM768 入口和部署配置，验证拒绝经典握手降级。
4. 执行密码回归和相关构建，检查最终差异，记录适用范围与实际结果。

已有用户修改保持原样。验收以实际运行结果为准；本地代码/配置完成不代表生产已部署。

## 标准依据

- [NIST 发布首批最终后量子标准，2024-08-13](https://www.nist.gov/news-events/news/2024/08/nist-releases-first-3-finalized-post-quantum-encryption-standards)：FIPS 203 定义 ML-KEM；FIPS 204 定义 ML-DSA。
- [Go 1.24 官方发布说明](https://go.dev/doc/go1.24)：crypto/tls 支持标准 X25519MLKEM768 混合密钥交换。

以上两个官方页面已于 2026-12-20 实际读取。未确认“2026 年 11 月初各大厂联名使用”的具体公告，不能将其视为已验证事实。

## 基线

- Spring：`mvn -o -q -Dtest=PqcTokenCryptoIntegrationTest,TokenProviderMlDsaIntegrationTest test` 退出 0。
- Go：`go test ./project/configs/auth ./project/internal/auth` 退出 0；签名配置包原本没有测试。
- 已有 ML-DSA-65 与 ML-KEM-768；Go 使用 CIRCL 1.6.5，Java 使用 Bouncy Castle 1.86。当前容器入口使用 HTTP。
- Spring 密文解码按不可信前缀直接分配数组；Java/Go 的部分密钥配置可触发临时密钥生成；Java 配置的 ML-DSA 密钥加载失败被忽略。

## 实施与验证

已实现：

- 四后端的 ML-KEM 配置必须同时提供公私钥，启动时执行真实封装/解封装自检；Java 同时检查 ML-KEM-768 参数集。
- 四后端仅接受固定 1088 字节 ML-KEM-768 encapsulation、12 字节 nonce 和至少 16 字节 GCM tag；在 Base64 解码和数组分配前限制长度。明文上限为 16 KiB，按 UTF-8 字节计算，足够容纳现有刷新令牌且避免无界内存分配。
- 现有 Base64 信封格式保持不变；真实旧格式密文和使用同一配置密钥的新实例均有回归验证。
- ML-DSA 配置错误、重复 kid、未知 active kid、错误参数或不配对密钥会使初始化失败；校验端仅持有公钥，未知 token kid 被拒绝。默认 active kid 选择按配置顺序确定。
- 签发 JWT 一次读取同一密钥条目的 kid/私钥，防止轮换并发导致签名与 kid 不一致；已使用并发签发/轮换验证。
- 持久密钥模式拒绝临时密钥和内存生成的轮换。Go 的 JWT 检查补齐 nbf、iat 类型和 exp 边界。
- 新增 `project/cmd/pqc-edge`：仅接受 TLS 1.3 / X25519MLKEM768，拒绝经典客户端降级，重新构造可信的转发地址，支持较大的 ML-DSA Authorization 头。该入口使用 Go 标准库的密码协议。

验证完成；原始日志和 `verification-summary.json` 位于 `artifacts/pqc-hardening-20261220/`。

| 检查 | 实际结果 |
| --- | --- |
| Spring 密码与完整认证集成 | 29 tests，0 failures / errors / skipped；实际严格密钥模式登录、密文落库、一次性刷新、伪造签名拒绝通过 |
| Cloud auth + shared crypto | 22 tests，0 failures / errors / skipped；包含版本化密钥、只验签工厂和轮换验证 |
| Quarkus 密码边界 | 15 tests，0 failures / errors / skipped；实际编译产品与测试类 |
| Go 配置、刷新密码、TLS 入口 | 三个 package 均通过；包含真实 TLS 1.3 / X25519MLKEM768 协商、经典客户端拒绝和可信转发验证 |
| 静态与构建 | Go vet、Go 主后端/入口 Windows 构建、TLS Docker 镜像 Go 1.25 构建、git diff --check 均通过 |
| Compose | 显式虚拟参数结构验证通过；确认后端 HTTP 不再发布，TLS 发布 8443；未启动生产应用 |

Java 合计 66 tests，全通过。Spring 首次完整集成因缺少数据库密码失败，随后使用本任务专用随机端口 MySQL / Redis 完成验证；这两个临时容器均已删除，原有服务保持原样。TLS 本地镜像为 `final-assignment-pqc-edge:local-test`。

本任务四轴自审（同一执行者；不是独立审查）：

- Spec：通过。已有信封/JWT 格式保留，配置错误与不配对密钥拒绝，实际认证路径和严格 TLS 入口符合本次目标。
- Standards：通过。使用 Bouncy Castle / CIRCL / Go 标准库已有实现；未自行实现密码算法；临时密钥、轮换、转发信任和证书边界已明确。
- Implementation Quality：通过。长度限制位于输入边界，配对校验位于密钥加载边界，签发使用单一快照；Java 三份回归测试对应独立构建模块，确保各后端契约一致。
- Verification & Evidence：通过。以上退出码、XML 报告、真实握手和 Compose 摘要均为实际执行结果；没有把镜像构建或单元测试表述为生产部署。

检查范围说明：全仓库 CI / 全量业务套件未运行，属于本次边界外的可选验证；本次没有修改业务模型、数据库 schema 或 UI，已编译相关后端产品/测试类并测试修改的密码与认证路径。全仓库其他模块的整体回归状态仍未验证。跨语言密钥转换、浏览器实测、生产流量容量和正式部署不属于已完成的本地验证，不能据此宣称跨端互通或生产验收。

## 配置与运行

开发配置保留既有默认值。加固运行需显式启用持久密钥策略：

| 运行端 | 配置 |
| --- | --- |
| Spring / Cloud auth / Quarkus | `JWT_ALGORITHM=ML-DSA-65`；`JWT_PQC_REQUIRE_PERSISTENT_KEYS=true`；提供 `JWT_ML_DSA_PRIVATE_KEY` / `JWT_ML_DSA_PUBLIC_KEY`、`JWT_ML_KEM_PRIVATE_KEY` / `JWT_ML_KEM_PUBLIC_KEY` |
| Go | `JWT_ALGORITHM=ML-DSA-65`；`PQC_REQUIRE_PERSISTENT_KEYS=true`；提供 `ML_DSA_PRIVATE_KEY` / `ML_DSA_PUBLIC_KEY`、`ML_KEM_PRIVATE_KEY` / `ML_KEM_PUBLIC_KEY` |

Java 密钥采用 PKCS#8 / SPKI PEM。Go 密钥采用 CIRCL 对应算法的 packed bytes，再做 Base64；不能把 Java PEM 原样传给 Go。密钥由私有密钥管理系统/受控文件供应，保留恢复副本。这里只接受最终 ML-DSA-65 和 ML-KEM-768，不使用旧 Kyber/Dilithium 变体。

ML-DSA 生产轮换通过受控配置变更/滚动重启完成：增加新 kid，保留未过期 JWT 对应的旧公钥，验证端先分发，再切换签发端；关闭 `ML_DSA_ROTATION_ENABLED`。ML-KEM 私钥更换涉及旧刷新令牌密文恢复，必须先保留旧私钥和安排迁移/到期窗口，不能直接删除旧钥。此次没有修改数据库记录或进行密钥迁移。

可以用同一 TLS 入口对接任一后端：

```powershell
cd final_assignment_backend_go
go run ./project/cmd/pqc-edge -listen :8443 -upstream http://127.0.0.1:9080 -tls-cert <certificate-chain.pem> -tls-key <private-key.pem>
```

上游默认 Spring；Cloud 网关、Go、Quarkus 可指定各自服务 URL。服务端和客户端都需要支持 X25519MLKEM768；老客户端会握手失败，入口不提供 HTTP 或经典 TLS 降级。证书必须被客户端信任，证书私钥文件只对服务运行账户可读。前端 API/WebSocket URL 应使用对应 HTTPS/WSS 地址，后端 CORS 配置应包含实际 HTTPS 前端 origin。

容器运行需先配置 `.env` 中的已有基础服务参数、上述 Java 密钥、`GO_ML_*` 的 Go 密钥，以及 `PQC_TLS_CERT_FILE` / `PQC_TLS_KEY_FILE`：

```powershell
docker compose -f compose.app.yml -f compose.pqc.yml config --quiet
docker compose -f compose.app.yml -f compose.pqc.yml up -d --build
```

这个可选 overlay 启用严格密钥模式并撤下两个后端的宿主机 HTTP 端口，仅发布 TLS 8443。`PQC_UPSTREAM` 默认 `http://spring-backend:8080`，可改成 `http://go-backend:8080`；overlay 默认启动原应用栈中的两种后端，因此需要为两者供应各自密钥。Cloud 验证服务需要先配置签发端对应的 ML-DSA 公钥/版本化 kid 列表，不能共享私钥。

## 验证边界

TLS 入口保护客户端到入口的混合密钥交换；TLS 证书认证仍属于现有证书体系。默认容器内部入口到后端是 HTTP，数据库、Redis、Kafka 等内部连接不在这次后量子 TLS 覆盖范围内，需在实际部署中隔离网络并分别验证其加密策略。指定 HTTPS 上游时，入口也要求该上游支持 TLS 1.3 / X25519MLKEM768。

本地真实密码测试证明配置边界、旧密文兼容和签发/验签；不等于 FIPS 认证、全部平台互通或生产已部署。此次未提供生产证书、HSM/KMS 集成、真实流量容量数据或跨语言密钥转换验证。
