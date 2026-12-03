## 上线前部署验收记录

- 时间：2026-12-03 00:48:09+08:00
- 模式：Prepare
- 项目：D:\code\startup_projects\thesis-chamber
- MySQL 容器：thesis-chamber-mysql / 数据库：thesis_chamber
- 应用端口：8080

### 验证结果
- Actuator health：UP
- Flyway：10 个版本全部 success=1
- 告警入口：待独立验收：使用 run-prelaunch-mysql-capacity.ps1 -IncludeAlerts
- 应用日志：D:\code\startup_projects\thesis-chamber\prelaunch-acceptance\app.out.log（ERROR 计数 0）
- 错误日志：D:\code\startup_projects\thesis-chamber\prelaunch-acceptance\app.err.log
- 操作：构建、启动 MySQL/Redis、空库迁移、启动应用
