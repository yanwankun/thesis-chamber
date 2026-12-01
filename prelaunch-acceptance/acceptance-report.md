# 第一阶段上线前验收记录（2026-11-30）

## 执行环境和命令

- 命令：`powershell -NoProfile -ExecutionPolicy Bypass -File scripts/run-prelaunch-acceptance.ps1`
- 结果：同步审计、Maven 测试、前端契约检查和生产构建全部通过。`app/target/surefire-reports/TEST-*.xml` 合计 109 tests，1 skipped，0 failures，0 errors；其中 `PreLaunchAcceptanceIntegrationTest` 8 tests。
- 页面联调：Vite `127.0.0.1:5173` 代理到 Spring Boot `127.0.0.1:8080`；后端以 test classpath 和 H2 MySQL 模式启动，空库应用 5 个 Flyway 迁移。测试入口只在 test classpath，正式 jar 不包含。测试用户为 `ui_admin`、`ui_user_a`、`ui_user_b`。

## 按任务记录

| 任务 | 结果与证据 | 尚需完成 |
|---|---|---|
| 150 | `node _audit_sync.js` 对照技术方案 70 个方法路径与实际 Controller 注解，并核对 24 张表与 V1～V5 迁移集合；H2 空库执行 5 个迁移成功。集成测试再对照运行中 Spring 注册的 70 条方法路径。 | 路由验收验证注册覆盖；各接口业务行为由对应业务回归测试覆盖。 |
| 151 | 真实 HTTP 用两普通用户和管理员验证跨租户资产/现金/流水读取 404、写入 404、USER 到管理接口 403、ADMIN 到用户接口 403、冻结后旧 JWT 401。 | 无。 |
| 152 | 7 天事件序列核对现金余额、费用资本化、跨午夜、双路径对账；`LedgerReadWriteIntegrationTest` 覆盖补录、更正、红冲、校准和三段式对账；`FxIntegrationTest` 覆盖汇率缺失与沿用。 | PRD §7.25-A 的 29 个例子尚未形成逐条追踪表。 |
| 153 | REPLAYING 到期重领、旧租约令牌失效、预检后并发写入、估值补偿及水位推进的集成测试通过。新增无租户上下文直接调用工作器的回归：PENDING 发布成功，FAILED 保持终态。 | 无。 |
| 154 | MySQL 8 验证库：366 估值行单事务 104ms，1825 持仓快照行 566ms，2000 密集流水行 537ms；一年 DAY 的 CUM_PNL 46ms、ASSET_MV 22ms、CASH 131ms，多标的按币种曲线 117ms；15 天标的流水首屏 20 条 138ms、汇总计数 2000。EXPLAIN 显示估值使用 idx_valuation_user_current、持仓使用 uk_holding_user_asset_current_time 且 filesort、流水使用 idx_trade_user_traded 扫描 2000 行。 | 技术方案 §5.13.5 要求的满窗口 720 时点历史补录发布，尚未完成单标的及多标的实际发布事务压测；当前数据只证明批量插入和读取。 |
| 155 | 浏览器逐页检查总览、持仓 55 条三页、目录 64 条两页、流水 25 条两页和现金；空用户无持仓/账户/流水。现金 1025.00、diff=0；页面入金 0.23 后批次 3 PUBLISHED、版本 2、流水 26 条、现金 1025.23、diff=0。不存在的批次显示错误提示；之前 HTTP 检查确认异步批次 PENDING 阶段旧版本保持。 | 无。 |
| 156 | 浏览器逐页查看收益、行情、收藏、认证登录和管理台用户/审计/行情源/调度/告警/字典/币种。收益缺失桶显示 `—`，30 天分页为 20/10；行情无报价时显示空态与休市信息；收藏组在退出并重新登录后仍可读，管理台按角色显示。 | 无。 |
| 157 | 隔离 MySQL 8 + Redis Full 部署通过：5 个 Flyway 迁移成功、Actuator UP、应用日志无 ERROR；SQL 备份恢复后 24 张业务表及 Flyway 行数完全一致，恢复探针为 12.34 CNY。管理员告警筛选真实 HTTP 200、探针 1 条。操作记录见 deployment-record.md。 | 无。 |

## 修复记录

- MySQL 多币种曲线的整数汇率 JSON 不再触发 BigDecimal 强制转换异常。
- 管理告警按类型筛选时，分页 SQL 正确传入筛选参数。
- 空现金账户显示待建账户提示，避免把缺数据误报为对账失败。
- 部署重建应用前先停旧进程，释放 Windows 上被占用的 jar；MySQL 命令改为 SQL 文件输入，恢复及计数已在 Docker 实测。

- `LedgerPublishService` 可认领租约已过期的重放/重建/对账批次。
- `HourlyValuationWorker` 发现全局活跃用户后逐租户计算，避免租户拦截阻断发现。
- `AdminUserService.freeze` 允许不填写冻结截止时间。
- `ReturnsQueryService` 对无估值日期保留空桶，汇总前过滤 `null`，避免 500。
- `PriceService.resolve` 的缺价业务异常不再将页面外层只读事务标记为回滚，持仓仍能显示缺价行。
- 新增异步账本批次轮询：登记后继续显示旧版本，`PUBLISHED` 后刷新，`FAILED` 提示查看批次。
- 修正行情时段测试对午休和周末的预期，避免当前时钟造成误报。
- 修正统一流水同毫秒跨来源翻页、上一页边界与账户/标的筛选；新增多行双向翻页回归。
- 汇总改为数据库全窗口聚合，计入买入费用、排除作废与反向行，避免 10 万行扫描上限造成静默少算。
- 补齐流水列表修订号、校准前、作废时间和汇率信息；页面汇总改为实际契约字段。
- 页面查询日期改用本地日历，避免 UTC 午夜边界错日；门禁在 web 目录执行生产构建。
- 修复批次工作器在租户上下文设置前认领导致定时任务持续报错；FAILED 批次不再被反复认领，租约到期的执行中批次仍可恢复。
- 前端注册用户名校验与服务端统一为 3～64 位；部署脚本遵从 .env 的 MySQL/Redis 端口，并加强隔离库及恢复完整性检查。

## 复现命令与结果

- 自动门禁：powershell -NoProfile -ExecutionPolicy Bypass -File scripts/run-prelaunch-acceptance.ps1；109 tests，1 skipped，0 failures/errors；前端生产构建通过。
- 部署恢复：powershell -NoProfile -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Full -Database thesis_chamber_acceptance -AllowDataLoss -AppPort 8081；记录见 deployment-record.md。
- MySQL 容量与告警：powershell -NoProfile -ExecutionPolicy Bypass -File scripts/run-prelaunch-mysql-capacity.ps1 -IncludeAlerts；2 tests 通过，真实告警入口 HTTP 200。写入性能数据为单次本机样本，事务批量写入使用 rewriteBatchedStatements=true。

## 仍待完成

154 的 720 时点历史补录发布和多标的发布事务验证。当前 LedgerPublishService 发布时只调用一次 ValuationSnapshotService.buildAndPublish，生成当前时点快照，尚无对受影响历史时点的重建循环。需实现历史影响窗口的候选构建、复用未变化标的快照、预算及原子切换后，再做满窗口压测。验收前不勾选 154。
验证环境 .env 未设置 JWT_SECRET，应用使用开发默认密钥；正式部署前必须配置随机密钥。容量报告只含本机单次样本，不能作为跨主机性能保证。
