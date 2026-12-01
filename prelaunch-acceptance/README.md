# 上线前验收（第一阶段 150～157）

本目录承载上线前验收的可重复执行产物。目标是把“人工点一遍”的验收拆成两类：

1. **自动化门禁**：每次代码变更都可重跑，防止回归。
2. **验证环境门禁**：Docker MySQL + Redis + 应用包 + 备份/恢复，发布前必须执行一次。

## 一键命令

```powershell
powershell -ExecutionPolicy Bypass -File scripts/run-prelaunch-acceptance.ps1
# 已有验证环境时追加：
powershell -ExecutionPolicy Bypass -File scripts/run-prelaunch-acceptance.ps1 -IncludeDeployment
```

`scripts/run-prelaunch-acceptance.ps1` 会依次执行：

- `node _audit_sync.js`
- `mvn -s .mvn-local-settings.xml -q test`
- `node prelaunch-acceptance/web-contract-check.mjs`
- `npm --prefix web run build`
- 可选：`scripts/prelaunch-deploy.ps1 -Mode Verify`

## 任务映射

| 任务 | 自动化覆盖 | 关键文件/命令 |
|---|---|---|
| 150 设计与接口覆盖 | 技术方案 70 条方法路径、真实 Spring Controller 注解、24 张表、5 个 Flyway 迁移逐项对照 | `node _audit_sync.js`；`_audit_sync.js` |
| 151 越权/会话回归 | 真实 HTTP：资产/现金/流水 404、跨租户写 404、用户访问管理台 403、管理员访问用户账本接口 403、冻结后旧 JWT 401 | `PreLaunchAcceptanceIntegrationTest#task151...` |
| 152 账本与对账回归 | 连续 7 天现金/交易、买入费用资本化、跨午夜建仓与末笔卖出、逐事件余额、资产派生值、双路径 reconciliation | `PreLaunchAcceptanceIntegrationTest#task152...` |
| 153 发布恢复回归 | REPLAYING 批次到期重领、旧 lease token 不能推进、预检后并发写入只成功一笔、估值补偿重算推进 watermark | `PreLaunchAcceptanceIntegrationTest#task153...`；`LedgerPublishService` |
| 154 容量/读性能 | H2 MySQL 模式 366 个估值点、1825 个持仓快照、2000 条流水；1 年曲线查询预算 2000ms 并输出耗时 | `PreLaunchAcceptanceIntegrationTest#task154...` |
| 155/156 用户页面与认证 | 路由/角色/强制改密、9 个视图 API 接入、空态/错误态/分页、金额 2 位、缺省 `—`、会话失效事件、禁止业务数据 localStorage/mock | `node prelaunch-acceptance/web-contract-check.mjs`；`npm --prefix web run build` |
| 157 部署/备份/恢复 | 构建、MySQL/Redis 健康等待、启动应用、Actuator、Flyway 历史、告警入口、`mysqldump`、重建库恢复、恢复后再健康检查 | `scripts/prelaunch-deploy.ps1` |

## 157 使用方式

`Restore` 和 `Full` 会重建 MySQL 数据库，必须显式确认：

```powershell
# 构建并启动 MySQL/Redis/应用
powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Prepare `
  -Database thesis_chamber_acceptance

# 检查健康、迁移和日志
powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Verify `
  -Database thesis_chamber_acceptance

# 备份
powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Backup `
  -Database thesis_chamber_acceptance

# 恢复指定备份；必须显式确认数据会被重建
powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Restore `
  -Database thesis_chamber_acceptance `
  -BackupFile prelaunch-acceptance/backups/<backup>.sql -AllowDataLoss

# 全流程；仍需显式确认
powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Full `
  -Database thesis_chamber_acceptance -AllowDataLoss
```

部署脚本会写 `prelaunch-acceptance/deployment-record.md`；应用日志写 `app.out.log` / `app.err.log`，PID 写 `app.pid`。告警入口的带数据验收使用 `scripts/run-prelaunch-mysql-capacity.ps1 -IncludeAlerts`；Verify 也支持传入 `-AdminToken <jwt>` 做只读检查。

## 当前结论

- 155：浏览器完成总览、持仓、目录、流水、现金的分页、金额、空态与错误态检查；页面入金发布后版本与余额刷新通过。
- 157：隔离 MySQL 8 + Redis 完成 Full 部署、迁移、备份恢复；真实管理员告警接口验收通过。见 deployment-record.md 与 acceptance-report.md。
- 154：MySQL 一年曲线、批量写入及密集流水读性能通过；720 时点的单标的和多标的历史发布事务尚未实现验收，保留待办。

复现 MySQL 容量与告警：powershell -NoProfile -ExecutionPolicy Bypass -File scripts/run-prelaunch-mysql-capacity.ps1 -IncludeAlerts。该命令只接受以 _acceptance 结尾的隔离库；详情见 acceptance-report.md。