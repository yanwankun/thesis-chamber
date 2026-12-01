# 账室前端（Vue 3 + Vite + Element Plus）

## 本地启动

前置：Node.js 20+（当前开发验证使用 Node 25）；后端默认运行在 `http://127.0.0.1:8080`。

```powershell
cd D:/code/startup_projects/thesis-chamber/web
npm install --cache .npm-cache
npm run dev
```

打开：<http://127.0.0.1:5173/>

Vite 开发代理：

- `/api/v1/*` -> `http://127.0.0.1:8080/api/v1/*`

如需覆盖接口地址，设置 `VITE_API_BASE_URL`。

## 构建

```powershell
npm run build
```

构建包含 `vue-tsc --noEmit` 类型检查；产物输出到 `web/dist`。

## 约定

- API 响应统一解包 `{ code, message, data, traceId }`。
- `HTTP 401` 或业务码 `2003` 会清空本地会话并回到登录页。
- 金额/数量展示保留两位小数；接口返回字符串，不做前端账本口径计算。
- 收藏与常看全部走后端接口，不使用 localStorage 保存业务数据。
