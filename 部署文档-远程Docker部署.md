# thesis-chamber 远程服务器部署文档（Docker）

> 适用范围：Linux 远程服务器（Ubuntu/Debian 为例），使用 Docker Compose 一键编排 MySQL 8、Redis 7、后端应用。
> 前端（`web/` Vite 工程）不在本文档范围，需要时另行用 Nginx 托管静态资源并反代 `/api/v1`。

## 架构总览

```text
互联网 ──► 服务器防火墙（仅放行 22 / 80 / 443 / 应用端口 8080）
                        │
                        ▼
              ┌─────────────────────────────┐
              │  Docker Compose 内部网络      │
              │                             │
              │  app  ──────► mysql (内部)   │
              │   │           (不暴露公网)    │
              │   └──────► redis (内部)      │
              │               (不暴露公网)    │
              └─────────────────────────────┘
```

- MySQL、Redis **不映射宿主机公网端口**，只有应用容器通过 Compose 内部网络访问，杜绝数据库直接暴露公网。
- 应用以 `prod` profile 启动，Flyway 在启动时自动执行数据库迁移（`classpath:db/migration`）。
- 数据持久化在 Docker named volume（`mysql-data` / `redis-data`），容器删除重建数据不丢。

## 交付文件清单（本仓库新增）

| 文件 | 用途 |
|---|---|
| `Dockerfile` | 多阶段构建：Maven 构建 jar → JRE 17 运行镜像 |
| `.dockerignore` | 排除 `.m2repo`、`node_modules`、日志、`.env` 等，减小构建上下文并防止敏感文件进镜像 |
| `docker-compose.prod.yml` | 生产编排：mysql + redis + app，含健康检查、依赖顺序、数据卷 |
| `.env.prod.example` | 生产环境变量模板，服务器上复制为 `.env.prod` |
| `deploy/maven-settings.xml` | 镜像内 Maven 阿里云镜像源，国内服务器加速依赖下载 |

---

## 一、服务器前置条件

1. 服务器已安装 Docker Engine 20.10+ 与 Docker Compose v2（`docker compose` 子命令）。未安装时（Ubuntu）：

```bash
# 安装 Docker（官方脚本，或使用 apt + docker.io 均可）
curl -fsSL https://get.docker.com | sh
sudo systemctl enable --now docker

# 验证
docker --version
docker compose version
```

2. 服务器能访问外网（拉取基础镜像 + Maven 下载依赖）。国内服务器建议配置 Docker 镜像加速器（`/etc/docker/daemon.json` 中配置 registry-mirrors）。
3.（可选）创建部署专用用户与目录：

```bash
sudo adduser --disabled-password deploy || true
sudo usermod -aG docker deploy
sudo mkdir -p /opt/thesis-chamber
sudo chown deploy:deploy /opt/thesis-chamber
```

以下命令默认在 `/opt/thesis-chamber` 目录执行。

---

## 二、上传代码到服务器

推荐 git 拉取（便于后续更新与回滚）：

```bash
cd /opt/thesis-chamber
git clone <你的仓库地址> .
# 若仓库为私有，按你团队习惯配置 deploy key 或使用 https 凭据
```

备选：本地打包上传（无 git 条件时）

```powershell
# Windows 本地 PowerShell：只同步部署必需文件
scp Dockerfile .dockerignore docker-compose.prod.yml .env.prod.example deploy/maven-settings.xml user@server:/opt/thesis-chamber/
# 源码也需要（镜像在服务器构建）：上传整个仓库源码或使用 git bundle
```

---

## 三、准备环境配置 `.env.prod`

```bash
cd /opt/thesis-chamber
cp .env.prod.example .env.prod
chmod 600 .env.prod
```

生成强随机密钥并填入对应字段：

```bash
# MySQL root 密码 / 应用账号密码 / Redis 密码
openssl rand -base64 24

# JWT_SECRET（必须 >= 32 字节，prod profile 下缺失会启动失败）
openssl rand -base64 48

root@iZ0jl0g8spm9zrh2em83j8Z:~/serverOpt/thesis-chamber# openssl rand -base64 24
ceA5k3d4QpOLTDsQO5ZTMzA+4UqjLeIG
root@iZ0jl0g8spm9zrh2em83j8Z:~/serverOpt/thesis-chamber# openssl rand -base64 48
2cUWSgKIn6tFA/o2zHhgIldJU1WBbMeZ5nzL6eOxkVYT96AmoU/KV3ESb2evRJUl
root@iZ0jl0g8spm9zrh2em83j8Z:~/serverOpt/thesis-chamber#
```

必须确认的字段：

| 字段 | 说明 |
|---|---|
| `MYSQL_ROOT_PASSWORD` | root 密码，仅容器内部初始化与运维用 |
| `MYSQL_PASSWORD` | 应用账号 `thesis_app` 的密码（首次启动自动建号授权） |
| `REDIS_PASSWORD` | 生产强制启用 |
| `JWT_SECRET` | `openssl rand -base64 48` 生成 |
| `APP_PORT` | 默认 8080。若要配合 Nginx 且不直接对外，设为 `127.0.0.1:8080` |
| `MARKET_*` / `FX_*` | 境外行情源默认关闭；服务器无法直连币安时保持 `MARKET_PROVIDERS_CRYPTO_ENABLED=false` |

---

## 四、启动服务（MySQL + Redis + 应用）

```bash
cd /opt/thesis-chamber

# 构建镜像并启动（首次或代码更新时）
docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build
```

Compose 的行为保证：

1. MySQL、Redis 健康检查通过（`healthy`）后，应用才会启动。
2. 应用启动时 Flyway 自动执行全部迁移脚本（V1 → V17）。
3. 应用健康检查连续失败会自动重启容器（`restart: unless-stopped`）。

---

## 五、验证部署

```bash
# 1. 三个容器均为 Up，且 mysql/redis 为 healthy、app 为 healthy
docker compose -f docker-compose.prod.yml --env-file .env.prod ps

# 2. 应用健康检查接口（服务器本机执行）
curl -s http://127.0.0.1:8080/api/v1/actuator/health
# 期望输出：{"status":"UP",...}

# 3. 确认 Flyway 迁移成功（日志中不应有 ERROR / Migration failed）
docker compose -f docker-compose.prod.yml --env-file .env.prod logs app | grep -i -E "flyway|migrat" | tail -30

# 4. 外网验证（浏览器或本机 curl 服务器公网 IP）
curl -s http://<服务器公网IP>:8080/api/v1/actuator/health
```

如外网访问不通，优先检查云厂商安全组 / 服务器防火墙（见第八节），再看应用日志。

---

## 六、日常运维命令

以下命令均需 `-f docker-compose.prod.yml --env-file .env.prod`，后文简写为 `$CP`：

```bash
CP='-f docker-compose.prod.yml --env-file .env.prod'

# 查看日志（实时跟踪 app）
docker compose $CP logs -f app

# 重启应用（不重建镜像）
docker compose $CP restart app

# 停止 / 启动全部
docker compose $CP down      # 不加 -v，数据卷保留
docker compose $CP up -d
```

### 更新部署（代码变更后）

```bash
cd /opt/thesis-chamber
git pull
docker compose $CP up -d --build app
# --build 会重新构建镜像；MySQL/Redis 容器不受影响
```

### 回滚

```bash
git checkout <上一个可用的 commit 或 tag>
docker compose $CP up -d --build app
```

> 注意：Flyway 迁移是向前执行的。如果新版本包含数据库结构变更，回滚代码后可能出现 schema 与代码不匹配（Flyway validate 报错）。涉及破坏性变更的版本，回滚前需先评估是否需要恢复数据库备份。

---

## 七、备份与恢复（MySQL）

### 手动备份

```bash
# 备份到服务器磁盘（容器内 mysqldump，密码从容器环境变量读取）
mkdir -p /opt/thesis-chamber/backups
docker exec thesis-chamber-mysql sh -c \
  'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --databases thesis_chamber --single-transaction --routines --triggers' \
  > /opt/thesis-chamber/backups/thesis_chamber_$(date +%F_%H%M).sql
```

### 定时备份（crontab，每天凌晨 3 点）

```bash
crontab -e
# 加入：
0 3 * * * docker exec thesis-chamber-mysql sh -c 'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --databases thesis_chamber --single-transaction --routines --triggers' > /opt/thesis-chamber/backups/thesis_chamber_$(date +\%F).sql 2>/dev/null
```

### 恢复

```bash
docker exec -i thesis-chamber-mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD"' \
  < /opt/thesis-chamber/backups/thesis_chamber_2026-01-01_0300.sql
```

---

## 八、安全加固清单（上线前逐项确认）

1. **防火墙**：只放行必要端口（Ubuntu UFW 示例）：

```bash
sudo ufw allow 22/tcp
sudo ufw allow 8080/tcp   # 应用端口；若用 Nginx 反代则放行 80/443 并改用 APP_PORT=127.0.0.1:8080
sudo ufw enable
```

2. **云安全组**：与防火墙同步放行；确认 3306 / 6379 **没有**出现在安全组放行列表。
3. **数据库不暴露公网**：`docker-compose.prod.yml` 中 mysql/redis 默认无 `ports` 映射，调试时也只允许绑 `127.0.0.1`。
4. **密钥管理**：`.env.prod` 权限 600，不入 git；泄露后立即更换 `JWT_SECRET`（会使所有登录态失效）与数据库密码。
5. **HTTPS（强烈建议）**：注册域名后用 Nginx/Caddy 反代 8080 并配 TLS，应用侧设 `APP_PORT=127.0.0.1:8080`。
6. **日志滚动**：Docker 默认 json-file 日志无上限，建议在 `/etc/docker/daemon.json` 配置：

```json
{
  "log-driver": "json-file",
  "log-opts": { "max-size": "20m", "max-file": "3" }
}
```

配置后 `sudo systemctl restart docker` 生效。

---

## 九、常见问题排查

| 现象 | 原因与处理 |
|---|---|
| app 容器启动即退出，日志含 `JWT_SECRET` 相关错误 | `.env.prod` 未填 `JWT_SECRET`（prod profile 必填），填入后 `docker compose $CP up -d` |
| app 日志 `Communications link failure` / `Access denied` | MySQL 未 healthy 或账号密码不一致；确认 `MYSQL_PASSWORD` 与 `.env.prod` 一致，首次建库后改 `MYSQL_USERNAME` 不会自动重建账号 |
| app 日志 Flyway `validate` 失败 | 数据库 schema 与代码版本不匹配（常见于回滚）；用备份恢复或核对迁移版本 |
| `docker compose up` 报端口占用 | 宿主机 8080 被占用，改 `.env.prod` 中 `APP_PORT` |
| Maven 构建缓慢/失败 | 服务器网络问题；`deploy/maven-settings.xml` 已配阿里云源，检查服务器 DNS 或代理 |
| 拉取镜像缓慢/失败 | 国内服务器配置 Docker registry mirror（`/etc/docker/daemon.json`） |
| 首次启动 kline 同步大量报错 | 服务器访问不了对应行情源；保持 `MARKET_PROVIDERS_CRYPTO_ENABLED=false` 等，或配置代理 |

---

## 十、后续可选项（当前未包含）

- 前端部署：Nginx 托管 `web/` 构建产物并反代 `/api/v1` 到 app 容器。
- CI/CD：GitHub Actions 构建镜像推送镜像仓库，服务器 `docker compose pull && up -d` 替代源码构建。
- 监控：接入 Prometheus + Grafana 抓取 `/api/v1/actuator/prometheus`（需补充依赖）。
