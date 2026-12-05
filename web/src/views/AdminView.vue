<template>
  <div class="page admin-page">
    <header class="page-header admin-header">
      <div>
        <div class="admin-eyebrow"><span class="live-dot"></span>ADMIN CONTROL</div>
        <h1>管理台</h1>
        <p>管理账号、审计、行情与运行配置。所有状态变更和配置写入均进入审计。</p>
      </div>
      <div class="header-actions">
        <span class="refresh-copy">最近刷新 {{ lastRefreshedAt ? formatDateTime(lastRefreshedAt) : '—' }}</span>
        <el-button :icon="Refresh" :loading="loading" @click="refreshAll">刷新</el-button>
      </div>
    </header>

    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <section class="admin-snapshot" aria-label="管理概览">
      <div class="snapshot-item">
        <span class="snapshot-label">待审批用户</span>
        <strong class="snapshot-value num">{{ pendingUsersTotal }}</strong>
        <span class="snapshot-note">{{ pendingUsersTotal ? '需要管理员处理' : '暂无待办' }}</span>
      </div>
      <div class="snapshot-item">
        <span class="snapshot-label">未恢复告警</span>
        <strong class="snapshot-value num" :class="{ danger: unresolvedAlertsTotal > 0 }">{{ unresolvedAlertsTotal }}</strong>
        <span class="snapshot-note">{{ unresolvedAlertsTotal ? '需要排查运行链路' : '运行链路无未恢复事件' }}</span>
      </div>
      <div class="snapshot-item">
        <span class="snapshot-label">行情源健康</span>
        <strong class="snapshot-value num">{{ overviewHealthyCount }} / {{ overviewProviders.length }}</strong>
        <span class="snapshot-note">{{ overviewUnknownCount }} 个尚未完成首次调用</span>
      </div>
      <div class="snapshot-item">
        <span class="snapshot-label">可用币种</span>
        <strong class="snapshot-value num">{{ currencyEnabledCount }} / {{ overviewCurrencies.length }}</strong>
        <span class="snapshot-note">启用项可作为现金账户候选</span>
      </div>
    </section>

    <!-- 左侧菜单由 AppLayout 提供；此处仅渲染当前管理分区。 -->
      <template v-if="activeTab === 'users'">
        <section class="admin-panel">
          <div class="panel-heading">
            <div>
              <h2>用户审批与状态</h2>
              <p>仅展示普通用户。管理员账号不会出现在列表中，也不能被审批、冻结或停用。</p>
            </div>
            <span class="panel-count">共 {{ usersTotal }} 人</span>
          </div>

          <div class="notice-line">
            <el-icon><Lock /></el-icon>
            <span><strong>权限边界</strong> 用户状态变化会立即使既有会话失效，所有操作必须填写原因并写入审计。</span>
          </div>

          <div class="admin-toolbar">
            <el-select v-hover-dismiss
              v-model="userFilters.status"
              clearable
              placeholder="全部状态"
              class="status-filter"
              @change="resetUsers"
            >
              <el-option value="PENDING" label="待审批" />
              <el-option value="ACTIVE" label="正常" />
              <el-option value="FROZEN" label="冻结" />
              <el-option value="DISABLED" label="已停用" />
              <el-option value="REJECTED" label="已拒绝" />
            </el-select>
            <el-button type="primary" :icon="Search" @click="resetUsers">查询</el-button>
            <span class="toolbar-hint">状态流转：待审批 → 正常 → 冻结 / 停用</span>
          </div>

          <div class="admin-table-wrap">
            <div class="table-scroll">
              <table class="data admin-table user-table">
                <thead>
                  <tr>
                    <th>用户</th>
                    <th>状态</th>
                    <th>注册时间</th>
                    <th>最近登录</th>
                    <th>原因 / 到期</th>
                    <th class="align-right">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in users" :key="String(item.id)">
                    <td>
                      <div class="identity-cell">
                        <strong>{{ item.username }}</strong>
                        <span class="mono-id">UID {{ item.id }}</span>
                      </div>
                    </td>
                    <td><span class="status-chip" :class="'status-' + String(item.status).toLowerCase()">{{ userStatusText(item.status) }}</span></td>
                    <td>{{ formatDateTime(item.createdAt) }}</td>
                    <td>{{ formatDateTime(item.lastLoginAt) }}</td>
                    <td>
                      <div class="reason-cell">
                        <span>{{ item.statusReason ?? '—' }}</span>
                        <small v-if="item.frozenUntil">冻结至 {{ formatDateTime(item.frozenUntil) }}</small>
                        <small v-else-if="item.lockedUntil">锁定至 {{ formatDateTime(item.lockedUntil) }}</small>
                      </div>
                    </td>
                    <td>
                      <div class="row-actions">
                        <el-button v-if="item.status === 'PENDING'" text type="primary" size="small" @click="openAction(item, 'approve')">审批</el-button>
                        <el-button v-if="item.status === 'PENDING'" text size="small" @click="openAction(item, 'reject')">拒绝</el-button>
                        <el-button v-if="item.status === 'ACTIVE'" text type="warning" size="small" @click="openAction(item, 'freeze')">冻结</el-button>
                        <el-button v-if="item.status === 'FROZEN'" text type="primary" size="small" @click="openAction(item, 'unfreeze')">解冻</el-button>
                        <el-button v-if="item.status === 'ACTIVE' || item.status === 'FROZEN'" text type="danger" size="small" @click="openAction(item, 'disable')">停用</el-button>
                        <el-button v-if="item.status === 'DISABLED'" text type="primary" size="small" @click="openAction(item, 'enable')">解封</el-button>
                        <el-button v-if="item.lockedUntil" text type="primary" size="small" @click="openAction(item, 'unlock')">解锁</el-button>
                      </div>
                    </td>
                  </tr>
                  <tr v-if="!users.length">
                    <td colspan="6"><div class="empty-state">当前筛选条件下没有用户</div></td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>

          <div class="mobile-user-list">
            <article v-for="item in users" :key="'mobile-' + String(item.id)" class="mobile-user-row">
              <div class="mobile-user-head">
                <div>
                  <strong>{{ item.username }}</strong>
                  <span class="mono-id">UID {{ item.id }}</span>
                </div>
                <span class="status-chip" :class="'status-' + String(item.status).toLowerCase()">{{ userStatusText(item.status) }}</span>
              </div>
              <div class="mobile-user-meta">
                <span>注册 {{ formatDateTime(item.createdAt) }}</span>
                <span>最近登录 {{ formatDateTime(item.lastLoginAt) }}</span>
                <span v-if="item.statusReason">原因：{{ item.statusReason }}</span>
                <span v-if="item.frozenUntil">冻结至 {{ formatDateTime(item.frozenUntil) }}</span>
              </div>
              <div class="row-actions">
                <el-button v-if="item.status === 'PENDING'" size="small" type="primary" @click="openAction(item, 'approve')">审批</el-button>
                <el-button v-if="item.status === 'PENDING'" size="small" @click="openAction(item, 'reject')">拒绝</el-button>
                <el-button v-if="item.status === 'ACTIVE'" size="small" @click="openAction(item, 'freeze')">冻结</el-button>
                <el-button v-if="item.status === 'FROZEN'" size="small" @click="openAction(item, 'unfreeze')">解冻</el-button>
                <el-button v-if="item.status === 'ACTIVE' || item.status === 'FROZEN'" size="small" type="danger" plain @click="openAction(item, 'disable')">停用</el-button>
                <el-button v-if="item.status === 'DISABLED'" size="small" type="primary" @click="openAction(item, 'enable')">解封</el-button>
                <el-button v-if="item.lockedUntil" size="small" type="primary" @click="openAction(item, 'unlock')">解锁</el-button>
              </div>
            </article>
            <div v-if="!users.length" class="empty-state">当前筛选条件下没有用户</div>
          </div>

          <Pager
            :total="usersTotal"
            :page-no="userFilters.pageNo"
            :page-size="userFilters.pageSize"
            @change="changeUserPage"
          />
        </section>
      </template>

      <template v-if="activeTab === 'audit'">
        <section class="admin-panel">
          <div class="panel-heading">
            <div>
              <h2>审计日志</h2>
              <p>只增不改不删。审批、拒绝、登录以及所有配置写入均可追溯。</p>
            </div>
            <span class="panel-count">共 {{ auditTotal }} 条</span>
          </div>

          <div class="admin-toolbar">
            <el-input
              v-model="auditFilters.action"
              clearable
              placeholder="精确动作，如 APPROVE"
              class="action-filter"
              @keyup.enter="resetAudit"
            />
            <el-select v-hover-dismiss v-model="auditFilters.result" clearable placeholder="全部结果" class="result-filter" @change="resetAudit">
              <el-option value="SUCCESS" label="成功" />
              <el-option value="REJECTED" label="拒绝" />
              <el-option value="FAILED" label="失败" />
            </el-select>
            <el-button type="primary" :icon="Search" @click="resetAudit">查询</el-button>
            <el-button @click="clearAuditFilters">清除</el-button>
          </div>

          <div class="table-scroll">
            <table class="data admin-table audit-table">
              <thead>
                <tr>
                  <th>时间</th>
                  <th>操作人</th>
                  <th>动作</th>
                  <th>对象</th>
                  <th>结果</th>
                  <th>说明</th>
                  <th>IP</th>
                  <th></th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in auditLogs" :key="String(item.id)">
                  <td class="nowrap">{{ formatDateTime(item.occurredAt) }}</td>
                  <td>{{ actorText(item.operator) }}</td>
                  <td><span class="action-code">{{ actionText(item.action) }}</span></td>
                  <td>{{ actorText(item.target) }}</td>
                  <td><span class="status-chip" :class="'status-' + String(item.result).toLowerCase()">{{ resultText(item.result) }}</span></td>
                  <td class="reason-column">{{ item.reason ?? '—' }}</td>
                  <td class="mono-id">{{ item.ip ?? '—' }}</td>
                  <td>
                    <el-button
                      v-if="item.beforeValue || item.afterValue"
                      text
                      size="small"
                      @click="openAuditDetail(item)"
                    >变更</el-button>
                  </td>
                </tr>
                <tr v-if="!auditLogs.length"><td colspan="8"><div class="empty-state">当前筛选条件下没有审计记录</div></td></tr>
              </tbody>
            </table>
          </div>

          <Pager
            :total="auditTotal"
            :page-no="auditFilters.pageNo"
            :page-size="auditFilters.pageSize"
            @change="changeAuditPage"
          />
        </section>
      </template>

      <template v-if="activeTab === 'currencies'">
        <section class="admin-panel">
          <div class="panel-heading">
            <div>
              <h2>币种管理</h2>
              <p>这是现金账户“可建币种”的唯一判据。新增或停用后，用户端候选会立即变化。</p>
            </div>
            <el-button type="primary" :icon="Plus" @click="openCurrency(null)">新增币种</el-button>
          </div>

          <div class="notice-line currency-notice">
            <el-icon><Coin /></el-icon>
            <span><strong>引用保护</strong> 有账户、流水或汇率行的币种只能停用，不能删除。CNY 为固定本位币，停用与删除入口始终禁用。</span>
          </div>

          <div class="table-scroll">
            <table class="data admin-table currency-table">
              <thead>
                <tr>
                  <th>币种</th>
                  <th>属性</th>
                  <th class="align-right">最新汇率</th>
                  <th>引用</th>
                  <th>状态</th>
                  <th class="align-right">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in currencies" :key="String(item.code)">
                  <td>
                    <div class="currency-identity">
                      <strong>{{ item.code }}</strong>
                      <span>{{ item.name }}</span>
                      <small>{{ item.symbol }} · {{ item.rateScale }} 位小数</small>
                    </div>
                  </td>
                  <td>
                    <div class="property-list">
                      <span v-if="item.isBase" class="subtle-chip">本位币</span>
                      <span v-else class="subtle-chip">Provider {{ item.providerKey || '—' }}</span>
                      <small>排序 {{ item.sortNo ?? '—' }}</small>
                    </div>
                  </td>
                  <td class="align-right">
                    <div class="rate-cell">
                      <strong class="num">{{ currencyRateText(item) }}</strong>
                      <small>{{ item.isBase ? '固定为 1' : item.rateDate ? formatDate(item.rateDate) : '待首次同步' }}</small>
                    </div>
                  </td>
                  <td>
                    <div class="reference-pills">
                      <span>账户 {{ item.accountCount ?? 0 }}</span>
                      <span>流水 {{ item.cashFlowCount ?? 0 }}</span>
                      <span>汇率 {{ item.fxRateCount ?? 0 }}</span>
                    </div>
                  </td>
                  <td>
                    <div class="currency-state">
                      <el-switch
                        :model-value="Boolean(item.enabled)"
                        :disabled="Boolean(item.isBase)"
                        :loading="currencySavingCode === String(item.code)"
                        @change="toggleCurrencyFromSwitch(item, $event)"
                      />
                      <span>{{ item.enabled ? '启用' : '停用' }}</span>
                    </div>
                  </td>
                  <td>
                    <div class="row-actions currency-actions">
                      <el-button text type="primary" size="small" :icon="Edit" @click="openCurrency(item)">编辑</el-button>
                      <el-button
                        v-if="!item.isBase"
                        text
                        type="primary"
                        size="small"
                        :icon="Coin"
                        @click="openFxRate(item)"
                      >汇率</el-button>
                      <el-tooltip :disabled="!currencyDeleteReason(item)" :content="currencyDeleteReason(item)">
                        <span>
                          <el-button
                            text
                            type="danger"
                            size="small"
                            :icon="Delete"
                            :disabled="!currencyDeletable(item)"
                            @click="openDeleteCurrency(item)"
                          >删除</el-button>
                        </span>
                      </el-tooltip>
                    </div>
                  </td>
                </tr>
                <tr v-if="!currencies.length"><td colspan="6"><div class="empty-state">暂无币种，请先新增本位币或其他币种</div></td></tr>
              </tbody>
            </table>
          </div>
        </section>
      </template>

      <template v-if="activeTab === 'datasources'">
        <div class="admin-split">
          <section class="admin-panel">
            <div class="panel-heading">
              <div>
                <h2>Provider 健康</h2>
                <p>UNKNOWN 表示进程重启后尚未完成首次调用，不视为健康。</p>
              </div>
              <span class="panel-count">{{ providerHealthyCount }} / {{ providerHealth.length }} 健康</span>
            </div>
            <div class="table-scroll">
              <table class="data admin-table">
                <thead>
                  <tr><th>实现</th><th>状态</th><th class="align-right">延迟</th><th>最近成功</th><th>错误</th></tr>
                </thead>
                <tbody>
                  <tr v-for="item in providerHealth" :key="String(item.provider)">
                    <td>
                      <div class="identity-cell">
                        <strong>{{ item.provider }}</strong>
                        <span class="capability-line">{{ capabilityText(item.capabilities) }}</span>
                      </div>
                    </td>
                    <td><span class="status-chip" :class="'status-' + String(item.status).toLowerCase()">{{ providerStatusText(item.status) }}</span></td>
                    <td class="align-right num">{{ item.latencyMs == null ? '—' : formatNumber(item.latencyMs, 0) + ' ms' }}</td>
                    <td>{{ formatDateTime(item.lastOkAt) }}</td>
                    <td class="reason-column">{{ item.lastError ?? '—' }}</td>
                  </tr>
                  <tr v-if="!providerHealth.length"><td colspan="5"><div class="empty-state">暂无 Provider 状态</div></td></tr>
                </tbody>
              </table>
            </div>
          </section>

          <section class="admin-panel">
            <div class="panel-heading">
              <div>
                <h2>默认路由</h2>
                <p>未指定 Provider 的取价请求使用此默认项。</p>
              </div>
            </div>
            <div class="default-provider">
              <label>默认 Provider</label>
              <el-select v-hover-dismiss v-model="dataSource.defaultProvider" filterable placeholder="选择默认 Provider">
                <el-option
                  v-for="item in providerConfigs"
                  :key="String(item.provider)"
                  :value="String(item.provider)"
                  :label="String(item.provider)"
                />
              </el-select>
              <p>保存配置后立即重新读取，不需要重启服务。连接凭据不会通过管理接口回显。</p>
              <el-button type="primary" :loading="savingDataSource" @click="saveDataSource">保存全部配置</el-button>
            </div>
          </section>
        </div>

        <section class="admin-panel mt">
          <div class="panel-heading">
            <div>
              <h2>行情源配置</h2>
              <p>修改启用态、超时、重试次数和非敏感参数。参数必须是 JSON 对象。</p>
            </div>
            <span class="panel-count">{{ providerConfigs.length }} 个 Provider</span>
          </div>
          <div class="table-scroll">
            <table class="data admin-table provider-table">
              <thead>
                <tr><th>Provider</th><th>启用</th><th>超时 ms</th><th>重试</th><th>参数 JSON</th></tr>
              </thead>
              <tbody>
                <tr v-for="item in providerConfigs" :key="String(item.provider)">
                  <td><strong>{{ item.provider }}</strong></td>
                  <td><el-switch v-model="item.enabled" /></td>
                  <td><el-input-number v-model="item.timeoutMs" :min="100" :max="30000" :step="100" size="small" controls-position="right" /></td>
                  <td><el-input-number v-model="item.maxRetries" :min="0" :max="10" size="small" controls-position="right" /></td>
                  <td><el-input v-model="item.paramsJson" size="small" class="params-input" /></td>
                </tr>
                <tr v-if="!providerConfigs.length"><td colspan="5"><div class="empty-state">暂无行情源配置</div></td></tr>
              </tbody>
            </table>
          </div>
        </section>
      </template>

      <template v-if="activeTab === 'valuation'">
        <section class="admin-panel">
          <div class="panel-heading">
            <div>
              <h2>估值调度与补偿</h2>
              <p>整点取价与历史重算共用任务锁；补偿水位只由成功完成的整点推进。</p>
            </div>
            <span class="status-chip" :class="'status-' + catchupState.toLowerCase()">{{ catchupStatusText(catchupState) }}</span>
          </div>

          <div class="run-strip">
            <div>
              <span>调度表达式</span>
              <strong class="num">{{ scheduler.cron || '—' }}</strong>
            </div>
            <div>
              <span>最近运行</span>
              <strong>{{ formatDateTime(scheduler.lastRunAt) }}</strong>
            </div>
            <div>
              <span>耗时</span>
              <strong class="num">{{ scheduler.costMs == null ? '—' : formatNumber(scheduler.costMs, 0) + ' ms' }}</strong>
            </div>
            <div>
              <span>失败率</span>
              <strong class="num">{{ formatPercent(scheduler.failureRate, 3) }}</strong>
            </div>
          </div>

          <div class="coverage-block">
            <div class="coverage-copy">
              <span>最近一次估值覆盖率</span>
              <strong class="num">{{ coverageText }}</strong>
            </div>
            <el-progress :percentage="coveragePercent" :stroke-width="8" :show-text="false" />
            <small>实际完成 {{ coverage.actual ?? 0 }} / 预期 {{ coverage.expected ?? 0 }}</small>
          </div>

          <div class="scheduler-grid">
            <div class="detail-block">
              <h3>启动补偿</h3>
              <dl class="detail-list">
                <div><dt>状态</dt><dd>{{ catchupStatusText(catchup.status) }}</dd></div>
                <div><dt>最近执行</dt><dd>{{ formatDateTime(catchup.lastRunAt) }}</dd></div>
                <div><dt>补齐 K 线</dt><dd class="num">{{ catchup.barsBackfilled ?? 0 }}</dd></div>
                <div><dt>补齐快照</dt><dd class="num">{{ catchup.snapshotsBackfilled ?? 0 }}</dd></div>
                <div><dt>跳过整点</dt><dd class="num">{{ catchup.skippedHours ?? 0 }}</dd></div>
                <div><dt>起始水位</dt><dd>{{ catchup.fromWatermark ?? '—' }}</dd></div>
                <div><dt>目标水位</dt><dd>{{ catchup.toWatermark ?? '—' }}</dd></div>
              </dl>
            </div>

            <div class="detail-block recalc-block">
              <h3>手动重算</h3>
              <p>区间最长 7 天。与定时任务互斥，未抢到锁时不会并发写入。</p>
              <div class="recalc-fields">
                <label>
                  <span>开始时间</span>
                  <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker
                    v-model="recalculate.from"
                    type="datetime"
                    value-format="YYYY-MM-DDTHH:mm:ss"
                    placeholder="开始时间"
                  />
</div>
                </label>
                <label>
                  <span>结束时间</span>
                  <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker
                    v-model="recalculate.to"
                    type="datetime"
                    value-format="YYYY-MM-DDTHH:mm:ss"
                    placeholder="结束时间"
                  />
</div>
                </label>
              </div>
              <el-button type="primary" :loading="recalculating" @click="submitRecalculate">提交重算</el-button>
              <div v-if="recalculateResult" class="result-note">
                <strong>{{ recalculateResult.accepted ? '任务已受理' : '任务未受理' }}</strong>
                <span>{{ recalculateText }}</span>
              </div>
            </div>
          </div>
        </section>
      </template>

      <template v-if="activeTab === 'alerts'">
        <section class="admin-panel">
          <div class="panel-heading">
            <div>
              <h2>运行告警</h2>
              <p>覆盖估值缺价、对账不一致、现金对账和 Provider 故障；已恢复告警同样保留。</p>
            </div>
            <span class="panel-count">共 {{ alertsTotal }} 条</span>
          </div>

          <div class="admin-toolbar">
            <el-input v-model="alertFilters.type" clearable placeholder="告警类型" class="action-filter" @keyup.enter="resetAlerts" />
            <el-select v-hover-dismiss
              v-model="alertFilters.resolved"
              clearable
              placeholder="全部恢复状态"
              class="result-filter"
              @change="resetAlerts"
            >
              <el-option :value="false" label="未恢复" />
              <el-option :value="true" label="已恢复" />
            </el-select>
            <el-button type="primary" :icon="Search" @click="resetAlerts">查询</el-button>
            <el-button @click="clearAlertFilters">清除</el-button>
          </div>

          <div class="table-scroll">
            <table class="data admin-table alert-table">
              <thead>
                <tr><th>时间</th><th>类型</th><th>等级</th><th>用户</th><th>消息</th><th>状态</th><th>恢复时间</th></tr>
              </thead>
              <tbody>
                <tr v-for="item in alerts" :key="String(item.id)">
                  <td class="nowrap">{{ formatDateTime(item.occurredAt) }}</td>
                  <td><span class="action-code">{{ alertTypeText(item.type) }}</span></td>
                  <td><span class="status-chip" :class="'status-' + String(item.level).toLowerCase()">{{ item.level }}</span></td>
                  <td>{{ item.userId ?? '—' }}</td>
                  <td class="message-column">{{ item.message }}</td>
                  <td><span class="status-chip" :class="item.resolved ? 'status-active' : 'status-pending'">{{ item.resolved ? '已恢复' : '未恢复' }}</span></td>
                  <td>{{ formatDateTime(item.resolvedAt) }}</td>
                </tr>
                <tr v-if="!alerts.length"><td colspan="7"><div class="empty-state">当前筛选条件下没有告警</div></td></tr>
              </tbody>
            </table>
          </div>

          <Pager
            :total="alertsTotal"
            :page-no="alertFilters.pageNo"
            :page-size="alertFilters.pageSize"
            @change="changeAlertPage"
          />
        </section>
      </template>

      <template v-if="activeTab === 'dictionary'">
        <section class="admin-panel">
          <div class="panel-heading">
            <div>
              <h2>资产大类</h2>
              <p>定义大类语义、默认单位、显示精度与兜底交易时段。</p>
            </div>
            <span class="readonly-badge">只读</span>
          </div>
          <div class="table-scroll">
            <table class="data admin-table">
              <thead>
                <tr><th>大类</th><th>名称</th><th>默认单位</th><th>精度</th><th>兜底时段 / 时区</th><th>V1</th></tr>
              </thead>
              <tbody>
                <tr v-for="item in dictionaryTypePageRows" :key="String(item.code)">
                  <td><span class="action-code">{{ item.code }}</span></td>
                  <td>{{ item.name }}</td>
                  <td>{{ item.unit }}</td>
                  <td class="num">{{ item.priceScale ?? '—' }} / {{ item.qtyScale ?? '—' }}</td>
                  <td>
                    <div class="reason-cell">
                      <span>{{ item.fallback?.session ?? '未配置（fail-open）' }}</span>
                      <small>{{ item.fallback?.timezone ?? '—' }} · {{ sessionSourceText(item.fallback?.sessionSource) }}</small>
                    </div>
                  </td>
                  <td><span class="status-chip" :class="item.inV1 ? 'status-active' : 'status-disabled'">{{ item.inV1 ? '启用' : '预览' }}</span></td>
                </tr>
                <tr v-if="!dictionaryTypes.length"><td colspan="6"><div class="empty-state">暂无资产大类</div></td></tr>
              </tbody>
            </table>
          </div>
          <Pager
            :total="dictionaryTypes.length"
            :page-no="dictionaryTypePage.pageNo"
            :page-size="dictionaryTypePage.pageSize"
            @change="changeDictionaryTypePage"
          />
        </section>

        <section class="admin-panel mt">
          <div class="panel-heading">
            <div>
              <h2>市场与交易所</h2>
              <p>市场行负责代码规则、币种、Provider 路由、精确时段和时区。</p>
            </div>
            <span class="readonly-badge">只读 · Flyway / 运维 SQL 维护</span>
          </div>
          <div class="table-scroll">
            <table class="data admin-table dictionary-market-table">
              <thead>
                <tr><th>市场</th><th>大类</th><th>代码规则</th><th>币种 / Provider</th><th>时段 / 来源</th><th>状态</th></tr>
              </thead>
              <tbody>
                <tr v-for="item in dictionaryMarketPageRows" :key="String(item.classCode) + '/' + String(item.marketCode)">
                  <td>
                    <div class="identity-cell">
                      <strong>{{ item.name }}</strong>
                      <span class="mono-id">{{ item.marketCode }}</span>
                    </div>
                  </td>
                  <td>{{ item.classCode }} · {{ item.className }}</td>
                  <td>
                    <div class="reason-cell">
                      <span>{{ item.symbolRule ?? '—' }}</span>
                      <small>{{ item.example ?? '—' }}</small>
                    </div>
                  </td>
                  <td>
                    <div class="reason-cell">
                      <span>{{ item.currency ?? '—' }}</span>
                      <small>{{ item.provider ?? '—' }}</small>
                    </div>
                  </td>
                  <td>
                    <div class="reason-cell">
                      <span>{{ item.session ?? '未配置（fail-open）' }}</span>
                      <small>{{ item.timezone ?? '—' }} · {{ sessionSourceText(item.sessionSource) }}</small>
                    </div>
                  </td>
                  <td><span class="status-chip" :class="item.state === 'ACTIVE' ? 'status-active' : 'status-preview'">{{ item.state === 'ACTIVE' ? '启用' : '预览' }}</span></td>
                </tr>
                <tr v-if="!dictionaryRows.length"><td colspan="6"><div class="empty-state">暂无市场字典</div></td></tr>
              </tbody>
            </table>
          </div>
          <Pager
            :total="dictionaryRows.length"
            :page-no="dictionaryMarketPage.pageNo"
            :page-size="dictionaryMarketPage.pageSize"
            @change="changeDictionaryMarketPage"
          />
        </section>
      </template>

      <template v-if="activeTab === 'registration'">
        <section class="admin-panel policy-panel">
          <div class="panel-heading">
            <div>
              <h2>注册策略</h2>
              <p>V1 固定审批制。注册提交后始终进入待审批状态，没有运行时切换入口。</p>
            </div>
            <span class="readonly-badge">只读</span>
          </div>

          <div class="policy-status">
            <div>
              <span>注册需要管理员审批</span>
              <strong>{{ formatBoolean(registrationConfig.approvalRequired, '开启', '关闭') }}</strong>
            </div>
            <span class="status-chip status-active">强制审批</span>
          </div>

          <dl class="policy-meta">
            <div><dt>策略模式</dt><dd>{{ registrationConfig.mode ?? '—' }}</dd></div>
            <div><dt>运行时修改</dt><dd>{{ registrationConfig.readonly ? '禁止' : '允许' }}</dd></div>
            <div><dt>新账号初始状态</dt><dd>PENDING</dd></div>
            <div><dt>可登录状态</dt><dd>ACTIVE</dd></div>
          </dl>

          <div class="notice-line">
            <el-icon><Lock /></el-icon>
            <span>邀请码、公开注册和运行时策略切换不在 V1 范围。该页面仅用于确认当前部署固定启用审批制。</span>
          </div>
        </section>
      </template>
    

    <el-dialog
      v-model="actionDialog.visible"
      :title="actionTitle"
      width="min(500px, calc(100vw - 24px))"
      destroy-on-close
    >
      <div class="dialog-context">
        <div>
          <span>目标用户</span>
          <strong>{{ actionDialog.username }}</strong>
        </div>
        <span class="mono-id">UID {{ actionDialog.userId }}</span>
      </div>
      <p class="dialog-impact">{{ actionImpact }}</p>
      <el-form label-position="top">
        <el-form-item v-if="actionDialog.action === 'freeze'" label="冻结至（留空表示手动解冻前一直冻结）">
          <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker
            v-model="actionDialog.until"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择自动恢复时间"
          />
</div>
        </el-form-item>
        <el-form-item label="操作原因（必填，写入审计）" required>
          <el-input
            v-model="actionDialog.reason"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="说明本次状态变更的原因"
          />
        </el-form-item>
      </el-form>
      <el-alert v-if="actionDialog.error" type="error" show-icon :closable="false" :title="actionDialog.error" class="mb" />
      <template #footer>
        <el-button @click="actionDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="actionDialog.saving" @click="submitAction">确认提交</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="currencyDialog.visible"
      :title="currencyDialog.existing ? '编辑币种 · ' + currencyDialog.code : '新增币种'"
      width="min(580px, calc(100vw - 24px))"
      destroy-on-close
    >
      <el-alert v-if="currencyDialog.error" type="error" show-icon :closable="false" :title="currencyDialog.error" class="mb" />
      <p class="dialog-impact">
        保存后会立即影响现金账户候选。代码是业务主键，创建后不可修改；需要换代码时请停用旧币种后新增。
      </p>
      <el-form label-position="top" class="modal-form-grid">
        <el-form-item label="币种代码" required>
          <el-input
            v-model="currencyDialog.code"
            :disabled="currencyDialog.existing"
            maxlength="8"
            placeholder="如 USD"
            @input="currencyDialog.code = currencyDialog.code.toUpperCase()"
          />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="currencyDialog.name" maxlength="64" placeholder="如 美元" />
        </el-form-item>
        <el-form-item label="符号" required>
          <el-input v-model="currencyDialog.symbol" maxlength="16" placeholder="如 $" />
        </el-form-item>
        <el-form-item label="汇率小数位" required>
          <el-input-number v-model="currencyDialog.rateScale" :min="0" :max="8" controls-position="right" />
        </el-form-item>
        <el-form-item label="Provider 键">
          <el-input
            v-model="currencyDialog.providerKey"
            :disabled="currencyDialog.isBase"
            maxlength="64"
            placeholder="留空时使用币种代码"
          />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number
            v-model="currencyDialog.sortNo"
            :min="0"
            :max="999999"
            :disabled="currencyDialog.isBase"
            controls-position="right"
          />
        </el-form-item>
      </el-form>
      <div v-if="currencyDialog.isBase" class="notice-line compact">
        <el-icon><Lock /></el-icon>
        <span>本位币只开放名称、符号和汇率小数位。Provider 与排序由系统固定。</span>
      </div>
      <template #footer>
        <el-button @click="currencyDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="currencyDialog.saving" @click="saveCurrency">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="fxRateDialog.visible"
      :title="'汇率 · ' + fxRateDialog.currency"
      width="min(560px, calc(100vw - 24px))"
      destroy-on-close
    >
      <div class="dialog-context">
        <div>
          <span>币种</span>
          <strong>{{ fxRateDialog.currency }} · {{ fxRateDialog.currencyName }}</strong>
        </div>
        <span class="mono-id">{{ fxRateDialog.latestRate == null ? '暂无汇率' : '最新 ' + fxRateDialog.latestRate }}</span>
      </div>
      <el-alert v-if="fxRateDialog.error" type="error" show-icon :closable="false" :title="fxRateDialog.error" class="mb" />
      <p class="dialog-impact">
        汇率只允许外币兑 CNY。已被记账采用的日期不可覆盖；汇率源未配置时仍可人工补录。
      </p>
      <el-form label-position="top" class="modal-form-grid">
        <el-form-item label="汇率日期" required>
          <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker
            v-model="fxRateDialog.rateDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="选择汇率日期"
          />
</div>
        </el-form-item>
        <el-form-item :label="fxRateDialog.currency + '/CNY 折算价'" required>
          <el-input
            v-model="fxRateDialog.rate"
            inputmode="decimal"
            placeholder="如 7.18000000，最多 8 位小数"
          />
        </el-form-item>
      </el-form>
      <el-form label-position="top">
        <el-form-item label="补录原因（必填，写入审计）" required>
          <el-input
            v-model="fxRateDialog.reason"
            maxlength="255"
            show-word-limit
            placeholder="说明汇率来源或补录原因"
          />
        </el-form-item>
      </el-form>
      <div v-if="fxRateDialog.syncMessage" class="result-note">{{ fxRateDialog.syncMessage }}</div>
      <template #footer>
        <el-button @click="fxRateDialog.visible = false">取消</el-button>
        <el-button :loading="fxRateDialog.syncing" @click="syncFxRate">从汇率源同步该日</el-button>
        <el-button type="primary" :loading="fxRateDialog.saving" @click="saveManualFxRate">保存补录</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="deleteDialog.visible"
      :title="'删除币种 · ' + deleteDialog.code"
      width="min(480px, calc(100vw - 24px))"
      destroy-on-close
    >
      <div class="delete-warning">
        <el-icon><Warning /></el-icon>
        <div>
          <strong>该操作不可撤销</strong>
          <p>删除后该币种会从字典和现金账户候选中移除。只有零账户、零流水、零汇率行时才允许删除。</p>
        </div>
      </div>
      <template #footer>
        <el-button @click="deleteDialog.visible = false">取消</el-button>
        <el-button type="danger" :loading="deleteDialog.saving" @click="confirmDeleteCurrency">确认删除</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="auditDetail.visible"
      title="审计变更详情"
      width="min(680px, calc(100vw - 24px))"
      destroy-on-close
    >
      <div class="audit-detail-head">
        <div>
          <span>动作</span>
          <strong>{{ actionText(auditDetail.item?.action) }}</strong>
        </div>
        <div>
          <span>时间</span>
          <strong>{{ formatDateTime(auditDetail.item?.occurredAt) }}</strong>
        </div>
        <div>
          <span>结果</span>
          <strong>{{ resultText(auditDetail.item?.result) }}</strong>
        </div>
      </div>
      <div class="audit-json-grid">
        <section>
          <h3>变更前</h3>
          <pre>{{ prettyJson(auditDetail.item?.beforeValue) }}</pre>
        </section>
        <section>
          <h3>变更后</h3>
          <pre>{{ prettyJson(auditDetail.item?.afterValue) }}</pre>
        </section>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Coin, Delete, Edit, Lock, Plus, Refresh, Search, Warning } from '@element-plus/icons-vue';
import { useRoute } from 'vue-router';
import Pager from '../components/Pager.vue';
import { adminApi, assetApi } from '../api/endpoints';
import {
  errorMessage as getErrorMessage,
  formatBoolean,
  formatDate,
  formatDateTime,
  formatNumber,
  formatPercent,
  localDate,
  localDateTimeInput,
  toArray,
  toRecord
} from '../utils/format';

interface ProviderConfigView {
  provider: string;
  enabled: boolean;
  timeoutMs: number;
  maxRetries: number;
  paramsJson: string;
}

const route = useRoute();
const adminTabs = ['users', 'audit', 'currencies', 'datasources', 'valuation', 'alerts', 'dictionary', 'registration'] as const;
type AdminTab = (typeof adminTabs)[number];

function normalizeAdminTab(value: unknown): AdminTab {
  return adminTabs.includes(value as AdminTab) ? (value as AdminTab) : 'users';
}

const activeTab = ref<AdminTab>(normalizeAdminTab(route.query.tab));
watch(
  () => route.query.tab,
  value => {
    const next = normalizeAdminTab(value);
    if (next === activeTab.value) return;
    activeTab.value = next;
    handleTabChange();
  }
);
const loading = ref(false);
const errorMessage = ref('');
const lastRefreshedAt = ref<Date | null>(null);

const pendingUsersTotal = ref(0);
const unresolvedAlertsTotal = ref(0);
const overviewProviders = ref<Record<string, any>[]>([]);
const overviewCurrencies = ref<Record<string, any>[]>([]);

const usersResult = ref<Record<string, any>>({});
const userFilters = reactive({ status: '', pageNo: 1, pageSize: 20 });
const auditResult = ref<Record<string, any>>({});
const auditFilters = reactive({ action: '', result: '', pageNo: 1, pageSize: 20 });
const dataSource = ref<Record<string, any>>({});
const valuationStatus = ref<Record<string, any>>({});
const providerConfigs = ref<ProviderConfigView[]>([]);
const alertsResult = ref<Record<string, any>>({});
const alertFilters = reactive<{ type: string; resolved: boolean | undefined; pageNo: number; pageSize: number }>({
  type: '',
  resolved: undefined,
  pageNo: 1,
  pageSize: 20
});
const dictionaryResult = ref<Record<string, any>>({});
const registrationConfig = ref<Record<string, any>>({});
const currenciesResult = ref<Record<string, any>>({});
const dictionaryTypePage = reactive({ pageNo: 1, pageSize: 10 });
const dictionaryMarketPage = reactive({ pageNo: 1, pageSize: 10 });

const savingDataSource = ref(false);
const recalculating = ref(false);
const recalculateResult = ref<Record<string, any> | null>(null);
const currencySavingCode = ref('');
const recalculateStart = new Date(Date.now() - 24 * 60 * 60 * 1000);
const recalculate = reactive({
  from: localDateTimeInput(recalculateStart),
  to: localDateTimeInput()
});

const actionDialog = reactive({
  visible: false,
  action: 'approve',
  userId: null as number | null,
  username: '',
  reason: '',
  until: '',
  error: '',
  saving: false
});

const currencyDialog = reactive({
  visible: false,
  existing: false,
  isBase: false,
  code: '',
  name: '',
  symbol: '',
  rateScale: 2,
  providerKey: '',
  sortNo: 999,
  enabled: true,
  error: '',
  saving: false
});

const fxRateDialog = reactive({
  visible: false,
  currency: '',
  currencyName: '',
  latestRate: null as string | null,
  rateDate: localDate(),
  rate: '',
  reason: '',
  syncMessage: '',
  error: '',
  syncing: false,
  saving: false
});

const deleteDialog = reactive({
  visible: false,
  code: '',
  name: '',
  saving: false
});

const auditDetail = reactive<{ visible: boolean; item: Record<string, any> | null }>({
  visible: false,
  item: null
});

const users = computed(() => toArray<Record<string, any>>(usersResult.value.items));
const usersTotal = computed(() => Number(usersResult.value.total ?? 0));
const auditLogs = computed(() => toArray<Record<string, any>>(auditResult.value.items));
const auditTotal = computed(() => Number(auditResult.value.total ?? 0));
const alerts = computed(() => toArray<Record<string, any>>(alertsResult.value.items));
const alertsTotal = computed(() => Number(alertsResult.value.total ?? 0));
const currencies = computed(() => toArray<Record<string, any>>(currenciesResult.value.items));
const dictionaryTypes = computed(() => toArray<Record<string, any>>(dictionaryResult.value.types));
const dictionaryRows = computed(() => {
  const rows: Array<Record<string, any>> = [];
  for (const type of dictionaryTypes.value) {
    for (const market of toArray<Record<string, any>>(type.markets)) {
      rows.push({
        ...market,
        classCode: type.code,
        className: type.name
      });
    }
  }
  return rows;
});
const dictionaryTypePageRows = computed(() => paginate(dictionaryTypes.value, dictionaryTypePage));
const dictionaryMarketPageRows = computed(() => paginate(dictionaryRows.value, dictionaryMarketPage));

const scheduler = computed(() => toRecord(valuationStatus.value.scheduler));
const catchup = computed(() => toRecord(scheduler.value.catchup));
const catchupState = computed(() => String(catchup.value.status ?? 'IDLE'));
const providerHealth = computed(() => toArray<Record<string, any>>(valuationStatus.value.providers));
const providerHealthyCount = computed(() => providerHealth.value.filter(item => item.status === 'UP').length);
const providerUnknownCount = computed(() => providerHealth.value.filter(item => item.status === 'UNKNOWN').length);
const overviewHealthyCount = computed(() => overviewProviders.value.filter(item => item.status === 'UP').length);
const overviewUnknownCount = computed(() => overviewProviders.value.filter(item => item.status === 'UNKNOWN').length);
const currencyEnabledCount = computed(() => overviewCurrencies.value.filter(item => Boolean(item.enabled)).length);
const coverage = computed(() => toRecord(scheduler.value.coverage));
const coveragePercent = computed(() => {
  const expected = Number(coverage.value.expected ?? 0);
  const actual = Number(coverage.value.actual ?? 0);
  if (!expected) return 0;
  return Math.max(0, Math.min(100, Math.round((actual / expected) * 100)));
});
const coverageText = computed(() => {
  return String(coverage.value.actual ?? 0) + ' / ' + String(coverage.value.expected ?? 0) + '（' + coveragePercent.value + '%）';
});

const actionTitles: Record<string, string> = {
  approve: '审批通过',
  reject: '拒绝注册',
  freeze: '冻结用户',
  unfreeze: '解冻用户',
  disable: '停用用户',
  enable: '解封用户',
  unlock: '解除登录锁定'
};
const actionTitle = computed(() => actionTitles[actionDialog.action] ?? '用户操作');
const actionImpact = computed(() => {
  const impacts: Record<string, string> = {
    approve: '审批通过后用户状态变为正常，可立即登录。',
    reject: '拒绝后用户进入终态，不能再次审批通过。',
    freeze: '冻结会立即使该用户现有会话失效；未填写到期时间时需人工解冻。',
    unfreeze: '解冻后恢复为正常状态，并按新的会话版本重新登录。',
    disable: '停用后只能显式解封，历史账本数据不会删除。',
    enable: '解封后用户恢复为正常状态。',
    unlock: '解锁只解除登录失败导致的临时锁定，用户状态不受影响。'
  };
  return impacts[actionDialog.action] ?? '';
});
const recalculateText = computed(() => {
  const result = recalculateResult.value;
  if (!result) return '';
  return [
    '状态 ' + String(result.status ?? '—'),
    '新增快照 ' + String(result.snapshots ?? 0),
    '涉及用户 ' + String(result.users ?? 0),
    result.message ? String(result.message) : ''
  ].filter(Boolean).join(' · ');
});

function paginate<T>(rows: T[], page: { pageNo: number; pageSize: number }): T[] {
  const start = (page.pageNo - 1) * page.pageSize;
  return rows.slice(start, start + page.pageSize);
}

function actorText(value: unknown): string {
  const record = toRecord(value);
  return [record.username, record.role].filter(Boolean).join(' · ') || '—';
}

function userStatusText(value: unknown): string {
  const map: Record<string, string> = {
    PENDING: '待审批',
    ACTIVE: '正常',
    FROZEN: '冻结',
    DISABLED: '已停用',
    REJECTED: '已拒绝'
  };
  return map[String(value)] ?? String(value ?? '—');
}

function providerStatusText(value: unknown): string {
  const map: Record<string, string> = {
    UP: '正常',
    DOWN: '故障',
    DEGRADED: '降级',
    UNKNOWN: '未探测',
    DISABLED: '停用'
  };
  return map[String(value)] ?? String(value ?? '—');
}

function catchupStatusText(value: unknown): string {
  const map: Record<string, string> = {
    IDLE: '尚未执行',
    RUNNING: '补偿中',
    PARTIAL: '部分完成',
    DONE: '已完成',
    FAILED: '失败'
  };
  return map[String(value ?? 'IDLE')] ?? String(value);
}

function actionText(value: unknown): string {
  const map: Record<string, string> = {
    APPROVE: '审批通过',
    REJECT: '拒绝注册',
    FREEZE: '冻结用户',
    UNFREEZE: '解冻用户',
    DISABLE: '停用用户',
    ENABLE: '解封用户',
    LOGIN: '登录',
    REGISTER: '注册',
    CURRENCY_CREATE: '新增币种',
    CURRENCY_UPDATE: '编辑币种',
    CURRENCY_DELETE: '删除币种',
    FX_RATE_SYNC: '同步汇率',
    FX_RATE_MANUAL_UPSERT: '人工补录汇率',
    VALUATION_RECALCULATE: '估值重算',
    ADMIN_ACTION: '管理员操作'
  };
  return map[String(value)] ?? String(value ?? '—');
}

function resultText(value: unknown): string {
  const map: Record<string, string> = {
    SUCCESS: '成功',
    PARTIAL: '部分成功',
    REJECTED: '拒绝',
    FAILED: '失败'
  };
  return map[String(value)] ?? String(value ?? '—');
}

function alertTypeText(value: unknown): string {
  const map: Record<string, string> = {
    STALE_PRICE: '价格过期',
    RECONCILE_MISMATCH: '估值对账不一致',
    CASH_RECONCILE_MISMATCH: '现金对账不一致',
    PROVIDER_DOWN: '行情源故障',
    COMPENSATION_PARTIAL: '启动补偿未完成'
  };
  return map[String(value)] ?? String(value ?? '—');
}

function sessionSourceText(value: unknown): string {
  const map: Record<string, string> = {
    MARKET: '市场精确',
    ASSET_CLASS: '大类兜底',
    FAIL_OPEN: 'fail-open',
    FAILOPEN: 'fail-open'
  };
  return map[String(value)] ?? String(value ?? '—');
}

function capabilityText(value: unknown): string {
  const rows = toArray<String>(value);
  return rows.length ? rows.join(' · ') : '尚未上报能力';
}

function currencyRateText(item: Record<string, any>): string {
  if (item.latestRate == null) return '—';
  return formatNumber(item.latestRate, Number(item.rateScale ?? 4));
}

function currencyDeletable(item: Record<string, any>): boolean {
  if (typeof item.deletable === 'boolean') return item.deletable;
  return !item.isBase
    && Number(item.accountCount ?? 0) === 0
    && Number(item.cashFlowCount ?? 0) === 0
    && Number(item.fxRateCount ?? 0) === 0;
}

function currencyDeleteReason(item: Record<string, any>): string {
  if (item.isBase) return '本位币不可删除';
  if (currencyDeletable(item)) return '';
  const parts: string[] = [];
  if (Number(item.accountCount ?? 0) > 0) parts.push(Number(item.accountCount) + ' 个账户');
  if (Number(item.cashFlowCount ?? 0) > 0) parts.push(Number(item.cashFlowCount) + ' 条流水');
  if (Number(item.fxRateCount ?? 0) > 0) parts.push(Number(item.fxRateCount) + ' 行汇率');
  return '存在引用：' + parts.join('、');
}

function prettyJson(value: unknown): string {
  if (value === null || value === undefined || value === '') return '—';
  try {
    const parsed = typeof value === 'string' ? JSON.parse(value) : value;
    return JSON.stringify(parsed, null, 2);
  } catch {
    return String(value);
  }
}

function normalizeProviderConfigs(value: unknown): ProviderConfigView[] {
  return toArray<Record<string, any>>(value).map(item => ({
    provider: String(item.provider ?? ''),
    enabled: Boolean(item.enabled),
    timeoutMs: Number(item.timeoutMs ?? 1000),
    maxRetries: Number(item.maxRetries ?? 0),
    paramsJson: JSON.stringify(item.params ?? {})
  }));
}

async function loadOverview(): Promise<void> {
  const [users, alerts, valuation, currencies] = await Promise.allSettled([
    adminApi.users({ status: 'PENDING', pageNo: 1, pageSize: 1 }),
    adminApi.alerts({ resolved: false, pageNo: 1, pageSize: 1 }),
    adminApi.valuationStatus(),
    adminApi.currencies()
  ]);

  if (users.status === 'fulfilled') pendingUsersTotal.value = Number(users.value.total ?? 0);
  if (alerts.status === 'fulfilled') unresolvedAlertsTotal.value = Number(alerts.value.total ?? 0);
  if (valuation.status === 'fulfilled') {
    overviewProviders.value = toArray<Record<string, any>>(valuation.value.providers);
  }
  if (currencies.status === 'fulfilled') {
    overviewCurrencies.value = toArray<Record<string, any>>(currencies.value.items);
  }
}

async function loadUsers(): Promise<void> {
  usersResult.value = await adminApi.users(userFilters);
}

async function loadAudit(): Promise<void> {
  auditResult.value = await adminApi.auditLogs(auditFilters);
}

async function loadDataSources(): Promise<void> {
  const [config, status] = await Promise.all([
    adminApi.dataSource(),
    adminApi.valuationStatus()
  ]);
  dataSource.value = config;
  providerConfigs.value = normalizeProviderConfigs(config.providers);
  valuationStatus.value = status;
}

async function loadValuation(): Promise<void> {
  valuationStatus.value = await adminApi.valuationStatus();
}

async function loadAlerts(): Promise<void> {
  alertsResult.value = await adminApi.alerts(alertFilters);
}

async function loadDictionary(): Promise<void> {
  dictionaryResult.value = await assetApi.catalog({ view: 'DICTIONARY' });
  dictionaryTypePage.pageNo = 1;
  dictionaryMarketPage.pageNo = 1;
}

async function loadRegistration(): Promise<void> {
  registrationConfig.value = await adminApi.registrationConfig();
}

async function loadCurrencies(): Promise<void> {
  currenciesResult.value = await adminApi.currencies();
  overviewCurrencies.value = toArray<Record<string, any>>(currenciesResult.value.items);
}

async function loadActive(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    if (activeTab.value === 'users') await loadUsers();
    else if (activeTab.value === 'audit') await loadAudit();
    else if (activeTab.value === 'currencies') await loadCurrencies();
    else if (activeTab.value === 'datasources') await loadDataSources();
    else if (activeTab.value === 'valuation') await loadValuation();
    else if (activeTab.value === 'alerts') await loadAlerts();
    else if (activeTab.value === 'dictionary') await loadDictionary();
    else if (activeTab.value === 'registration') await loadRegistration();
    lastRefreshedAt.value = new Date();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '管理台数据加载失败');
  } finally {
    loading.value = false;
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([loadOverview(), loadActive()]);
}

function handleTabChange(): void {
  void loadActive();
}

function resetUsers(): void {
  userFilters.pageNo = 1;
  void loadUsers();
}

function changeUserPage(page: number): void {
  userFilters.pageNo = page;
  void loadUsers();
}

function resetAudit(): void {
  auditFilters.pageNo = 1;
  void loadAudit();
}

function clearAuditFilters(): void {
  auditFilters.action = '';
  auditFilters.result = '';
  resetAudit();
}

function changeAuditPage(page: number): void {
  auditFilters.pageNo = page;
  void loadAudit();
}

function resetAlerts(): void {
  alertFilters.pageNo = 1;
  void loadAlerts();
}

function clearAlertFilters(): void {
  alertFilters.type = '';
  alertFilters.resolved = undefined;
  resetAlerts();
}

function changeAlertPage(page: number): void {
  alertFilters.pageNo = page;
  void loadAlerts();
}

function changeDictionaryTypePage(page: number): void {
  dictionaryTypePage.pageNo = page;
}

function changeDictionaryMarketPage(page: number): void {
  dictionaryMarketPage.pageNo = page;
}

function openAction(item: Record<string, any>, action: string): void {
  actionDialog.visible = true;
  actionDialog.action = action;
  actionDialog.userId = Number(item.id);
  actionDialog.username = String(item.username ?? '');
  actionDialog.reason = '';
  actionDialog.until = '';
  actionDialog.error = '';
  actionDialog.saving = false;
}

async function submitAction(): Promise<void> {
  if (!actionDialog.userId) return;
  if (!actionDialog.reason.trim()) {
    actionDialog.error = '请填写操作原因，原因将写入审计日志。';
    return;
  }
  if (actionDialog.action === 'freeze' && actionDialog.until) {
    const until = new Date(actionDialog.until);
    if (Number.isNaN(until.getTime()) || until.getTime() <= Date.now()) {
      actionDialog.error = '冻结到期时间必须晚于当前时间。';
      return;
    }
  }

  actionDialog.saving = true;
  actionDialog.error = '';
  try {
    await adminApi.userAction(actionDialog.userId, actionDialog.action, {
      reason: actionDialog.reason.trim(),
      until: actionDialog.action === 'freeze' && actionDialog.until ? actionDialog.until : undefined
    });
    ElMessage.success(actionTitle.value + '成功');
    actionDialog.visible = false;
    await Promise.all([loadUsers(), loadOverview()]);
  } catch (error) {
    actionDialog.error = getErrorMessage(error, '用户操作失败');
  } finally {
    actionDialog.saving = false;
  }
}

async function saveDataSource(): Promise<void> {
  savingDataSource.value = true;
  try {
    const providers = providerConfigs.value.map(item => {
      let parsed: unknown;
      try {
        parsed = JSON.parse(item.paramsJson || '{}');
      } catch {
        throw new Error(item.provider + ' 的参数 JSON 格式不正确');
      }
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        throw new Error(item.provider + ' 的参数必须是 JSON 对象');
      }
      const params = Object.fromEntries(
        Object.entries(parsed as Record<string, unknown>).map(([key, value]) => [key, String(value)])
      );
      return {
        provider: item.provider,
        enabled: item.enabled,
        timeoutMs: item.timeoutMs,
        maxRetries: item.maxRetries,
        params
      };
    });

    const saved = await adminApi.updateDataSource({
      defaultProvider: dataSource.value.defaultProvider,
      providers
    });
    dataSource.value = saved;
    providerConfigs.value = normalizeProviderConfigs(saved.providers);
    ElMessage.success('行情源配置已保存并重新读取');
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '行情源配置保存失败'));
  } finally {
    savingDataSource.value = false;
  }
}

async function submitRecalculate(): Promise<void> {
  if (!recalculate.from || !recalculate.to) {
    ElMessage.error('请选择完整重算区间');
    return;
  }
  recalculating.value = true;
  recalculateResult.value = null;
  try {
    recalculateResult.value = await adminApi.recalculate({
      from: recalculate.from,
      to: recalculate.to
    });
    await loadValuation();
    if (recalculateResult.value.accepted) ElMessage.success('重算任务已完成');
    else ElMessage.warning(String(recalculateResult.value.message ?? '重算任务未受理'));
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '重算提交失败'));
  } finally {
    recalculating.value = false;
  }
}

function openCurrency(item: Record<string, any> | null): void {
  currencyDialog.visible = true;
  currencyDialog.existing = Boolean(item);
  currencyDialog.isBase = Boolean(item?.isBase);
  currencyDialog.code = String(item?.code ?? '').toUpperCase();
  currencyDialog.name = String(item?.name ?? '');
  currencyDialog.symbol = String(item?.symbol ?? '');
  currencyDialog.rateScale = Number(item?.rateScale ?? 4);
  currencyDialog.providerKey = String(item?.providerKey ?? '');
  currencyDialog.sortNo = Number(item?.sortNo ?? 999);
  currencyDialog.enabled = item?.enabled == null ? true : Boolean(item.enabled);
  currencyDialog.error = '';
  currencyDialog.saving = false;
}

async function saveCurrency(): Promise<void> {
  const code = currencyDialog.code.trim().toUpperCase();
  if (!/^[A-Z0-9]{3,8}$/.test(code)) {
    currencyDialog.error = '币种代码必须为 3-8 位大写字母或数字';
    return;
  }
  if (!currencyDialog.name.trim() || !currencyDialog.symbol.trim()) {
    currencyDialog.error = '名称和符号不能为空';
    return;
  }

  currencyDialog.saving = true;
  currencyDialog.error = '';
  try {
    const body: Record<string, unknown> = {
      code,
      name: currencyDialog.name.trim(),
      symbol: currencyDialog.symbol.trim(),
      rateScale: currencyDialog.rateScale,
      enabled: currencyDialog.enabled,
      sortNo: currencyDialog.sortNo
    };
    if (!currencyDialog.isBase) {
      body.providerKey = currencyDialog.providerKey.trim();
    }
    if (currencyDialog.existing) await adminApi.updateCurrency(code, body);
    else await adminApi.createCurrency(body);
    ElMessage.success(currencyDialog.existing ? '币种已更新' : '币种已新增');
    currencyDialog.visible = false;
    await Promise.all([loadCurrencies(), loadOverview()]);
  } catch (error) {
    currencyDialog.error = getErrorMessage(error, '币种保存失败');
  } finally {
    currencyDialog.saving = false;
  }
}

function openFxRate(item: Record<string, any>): void {
  fxRateDialog.visible = true;
  fxRateDialog.currency = String(item.code);
  fxRateDialog.currencyName = String(item.name ?? '');
  fxRateDialog.latestRate = item.latestRate == null ? null : String(item.latestRate);
  fxRateDialog.rateDate = localDate();
  fxRateDialog.rate = item.latestRate == null ? '' : String(item.latestRate);
  fxRateDialog.reason = '';
  fxRateDialog.syncMessage = '';
  fxRateDialog.error = '';
  fxRateDialog.syncing = false;
  fxRateDialog.saving = false;
}

async function syncFxRate(): Promise<void> {
  if (!fxRateDialog.rateDate) {
    fxRateDialog.error = '请选择汇率日期';
    return;
  }
  fxRateDialog.syncing = true;
  fxRateDialog.error = '';
  fxRateDialog.syncMessage = '';
  try {
    const result = await adminApi.syncFxRates({
      currency: fxRateDialog.currency,
      from: fxRateDialog.rateDate,
      to: fxRateDialog.rateDate
    });
    const succeeded = Number(result.succeeded ?? 0);
    const failed = Number(result.failed ?? 0);
    const items = toArray<Record<string, any>>(result.items);
    const successful = items.find(item => Boolean(item.success));
    if (successful?.rate != null) {
      fxRateDialog.rate = String(successful.rate);
      fxRateDialog.latestRate = String(successful.rate);
    }
    const failure = items.find(item => !item.success)?.message;
    fxRateDialog.syncMessage = '同步结果：成功 ' + succeeded + '，失败 ' + failed
      + (failure ? '。' + String(failure) : '');
    if (succeeded > 0) {
      ElMessage.success('汇率已同步');
      await loadCurrencies();
    } else {
      ElMessage.warning(failure ? String(failure) : '未取得可用汇率，请人工补录');
    }
  } catch (error) {
    fxRateDialog.error = getErrorMessage(error, '汇率同步失败');
  } finally {
    fxRateDialog.syncing = false;
  }
}

async function saveManualFxRate(): Promise<void> {
  const rateText = fxRateDialog.rate.trim();
  const rate = Number(rateText);
  if (!fxRateDialog.rateDate) {
    fxRateDialog.error = '请选择汇率日期';
    return;
  }
  if (!/^\d+(\.\d{1,8})?$/.test(rateText) || !Number.isFinite(rate) || rate <= 0) {
    fxRateDialog.error = '汇率必须为正数，且最多 8 位小数';
    return;
  }
  if (!fxRateDialog.reason.trim()) {
    fxRateDialog.error = '请填写补录原因';
    return;
  }
  fxRateDialog.saving = true;
  fxRateDialog.error = '';
  try {
    await adminApi.upsertManualFxRate(fxRateDialog.currency, fxRateDialog.rateDate, {
      rate: rateText,
      reason: fxRateDialog.reason.trim()
    });
    ElMessage.success('汇率已补录');
    fxRateDialog.visible = false;
    await Promise.all([loadCurrencies(), loadOverview()]);
  } catch (error) {
    fxRateDialog.error = getErrorMessage(error, '汇率补录失败');
  } finally {
    fxRateDialog.saving = false;
  }
}

async function toggleCurrency(item: Record<string, any>, nextEnabled: boolean): Promise<void> {
  if (item.isBase) return;
  if (!nextEnabled) {
    try {
      await ElMessageBox.confirm(
        '停用后该币种不再同步汇率、不能再新建账户；已有账户、历史流水与历史汇率曲线不受影响。确认停用？',
        '停用币种 · ' + String(item.code),
        { type: 'warning', confirmButtonText: '确认停用', cancelButtonText: '取消' }
      );
    } catch {
      return;
    }
  }

  currencySavingCode.value = String(item.code);
  try {
    await adminApi.updateCurrency(String(item.code), {
      code: item.code,
      name: item.name,
      symbol: item.symbol,
      rateScale: item.rateScale,
      providerKey: item.providerKey,
      enabled: nextEnabled,
      sortNo: item.sortNo
    });
    ElMessage.success(nextEnabled ? '币种已启用' : '币种已停用');
    await Promise.all([loadCurrencies(), loadOverview()]);
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '币种状态更新失败'));
    await loadCurrencies();
  } finally {
    currencySavingCode.value = '';
  }
}

function toggleCurrencyFromSwitch(item: Record<string, any>, value: string | number | boolean): void {
  void toggleCurrency(item, value === true);
}

function openDeleteCurrency(item: Record<string, any>): void {
  if (!currencyDeletable(item)) return;
  deleteDialog.visible = true;
  deleteDialog.code = String(item.code);
  deleteDialog.name = String(item.name ?? '');
  deleteDialog.saving = false;
}

async function confirmDeleteCurrency(): Promise<void> {
  deleteDialog.saving = true;
  try {
    await adminApi.deleteCurrency(deleteDialog.code);
    ElMessage.success('币种已删除');
    deleteDialog.visible = false;
    await Promise.all([loadCurrencies(), loadOverview()]);
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '币种删除失败'));
  } finally {
    deleteDialog.saving = false;
  }
}

function openAuditDetail(item: Record<string, any>): void {
  auditDetail.item = item;
  auditDetail.visible = true;
}

onMounted(() => {
  void Promise.all([loadOverview(), loadUsers()]);
  lastRefreshedAt.value = new Date();
});
</script>

<style scoped>
.admin-page {
  --el-color-primary: var(--ink);
  --el-color-primary-light-3: #3f433f;
  --el-color-primary-light-5: #626760;
  --el-color-primary-light-7: #91968f;
  --el-color-primary-light-8: #b7bbb4;
  --el-color-primary-light-9: var(--wash);
  --el-color-primary-dark-2: #090a09;
}

.admin-header {
  align-items: flex-start;
  margin-bottom: 14px;
}

.admin-eyebrow {
  display: flex;
  align-items: center;
  gap: 7px;
  margin-bottom: 5px;
  color: var(--ink-3);
  font: 10px/1.2 "Cascadia Mono", Consolas, monospace;
  letter-spacing: 0.13em;
}

.live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--down);
  box-shadow: 0 0 0 3px rgba(46, 99, 80, 0.1);
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.refresh-copy {
  color: var(--ink-3);
  font-size: 12px;
}

.admin-snapshot {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-bottom: 16px;
  border: 1px solid var(--rule);
  border-radius: 6px;
  background: var(--sheet);
  overflow: hidden;
}

.snapshot-item {
  min-width: 0;
  padding: 14px 16px;
  border-right: 1px solid var(--rule);
}

.snapshot-item:last-child {
  border-right: 0;
}

.snapshot-label,
.snapshot-note {
  display: block;
  color: var(--ink-3);
  font-size: 11.5px;
}

.snapshot-value {
  display: block;
  margin: 5px 0 3px;
  font-size: 23px;
  line-height: 1.15;
  font-weight: 600;
}

.snapshot-value.danger {
  color: var(--up);
}

.admin-panel {
  min-width: 0;
  padding: 18px;
  border: 1px solid var(--rule);
  border-radius: 6px;
  background: var(--sheet);
}

.panel-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 18px;
  margin-bottom: 14px;
}

.panel-heading h2 {
  margin: 0;
  font-size: 16px;
}

.panel-heading p {
  max-width: 760px;
  margin: 5px 0 0;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.65;
}

.panel-count,
.readonly-badge {
  flex: none;
  color: var(--ink-3);
  font: 11px/1.5 "Cascadia Mono", Consolas, monospace;
  white-space: nowrap;
}

.readonly-badge {
  padding: 3px 7px;
  border: 1px solid var(--rule-2);
  border-radius: 3px;
  background: var(--wash);
}

.notice-line {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  margin: 0 0 14px;
  padding: 10px 12px;
  border: 1px solid var(--rule-2);
  border-radius: 4px;
  background: #f6f6f0;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.65;
}

.notice-line.compact {
  margin: 2px 0 0;
}

.notice-line .el-icon {
  flex: none;
  margin-top: 2px;
}

.admin-toolbar {
  display: flex;
  align-items: center;
  gap: 9px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.status-filter {
  width: 142px;
}

.action-filter {
  width: 220px;
}

.result-filter {
  width: 146px;
}

.toolbar-hint {
  margin-left: auto;
  color: var(--ink-3);
  font-size: 11.5px;
}

.admin-table {
  font-size: 12.5px;
}

.admin-table th {
  padding-top: 10px;
  padding-bottom: 10px;
  background: #f7f7f2;
}

.admin-table td {
  padding-top: 11px;
  padding-bottom: 11px;
}

.user-table {
  min-width: 850px;
}

.audit-table {
  min-width: 980px;
}

.currency-table {
  min-width: 960px;
}

.provider-table {
  min-width: 820px;
}

.alert-table {
  min-width: 900px;
}

.dictionary-market-table {
  min-width: 980px;
}

.align-right {
  text-align: right !important;
}

.identity-cell,
.currency-identity,
.reason-cell,
.rate-cell,
.property-list,
.currency-state {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.identity-cell strong,
.currency-identity strong {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.currency-identity strong {
  font: 600 15px/1.3 "Cascadia Mono", Consolas, monospace;
}

.currency-identity span {
  color: var(--ink-2);
}

.currency-identity small,
.reason-cell small,
.rate-cell small,
.property-list small {
  color: var(--ink-3);
  font-size: 11px;
  line-height: 1.5;
}

.mono-id {
  color: var(--ink-3);
  font: 10.5px/1.5 "Cascadia Mono", Consolas, monospace;
}

.reason-column,
.message-column {
  max-width: 280px;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.message-column {
  min-width: 220px;
}

.status-chip {
  display: inline-flex;
  align-items: center;
  min-height: 20px;
  padding: 1px 7px;
  border: 1px solid currentColor;
  border-radius: 3px;
  font-size: 10.5px;
  line-height: 1.35;
  white-space: nowrap;
}

.status-active,
.status-success,
.status-up,
.status-done {
  color: var(--down);
}

.status-pending,
.status-running,
.status-frozen,
.status-warn,
.status-degraded {
  color: var(--in);
}

.status-disabled,
.status-rejected,
.status-failed,
.status-down,
.status-idle {
  color: var(--rev);
}

.status-unknown,
.status-partial,
.status-preview {
  color: var(--out);
}

.status-error {
  color: var(--up);
}

.action-code {
  display: inline-block;
  max-width: 190px;
  overflow: hidden;
  color: var(--ink-2);
  font: 10.5px/1.5 "Cascadia Mono", Consolas, monospace;
  text-overflow: ellipsis;
  vertical-align: middle;
}

.row-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 2px;
  flex-wrap: wrap;
}

.row-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.currency-actions {
  flex-wrap: nowrap;
}

.subtle-chip,
.reference-pills span {
  display: inline-flex;
  width: fit-content;
  padding: 1px 6px;
  border-radius: 3px;
  background: var(--wash);
  color: var(--ink-2);
  font: 10.5px/1.6 "Cascadia Mono", Consolas, monospace;
  white-space: nowrap;
}

.reference-pills {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
  min-width: 150px;
}

.currency-state {
  grid-template-columns: auto 1fr;
  align-items: center;
  gap: 7px;
  color: var(--ink-3);
  font-size: 11px;
}

.rate-cell {
  justify-items: end;
}

.rate-cell strong {
  font-size: 12.5px;
}

.admin-split {
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) minmax(320px, 0.75fr);
  gap: 14px;
}

.default-provider {
  display: grid;
  align-content: start;
  gap: 10px;
  max-width: 430px;
}

.default-provider label {
  color: var(--ink-2);
  font-size: 12px;
}

.default-provider p {
  margin: 2px 0 8px;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.65;
}

.params-input {
  min-width: 280px;
  font-family: "Cascadia Mono", Consolas, monospace;
}

.capability-line {
  color: var(--ink-3);
  font-size: 10.5px;
  line-height: 1.45;
}

.run-strip {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-bottom: 16px;
  border-top: 1px solid var(--rule);
  border-bottom: 1px solid var(--rule);
}

.run-strip > div {
  display: grid;
  gap: 4px;
  min-width: 0;
  padding: 12px 14px;
  border-right: 1px solid var(--rule);
}

.run-strip > div:last-child {
  border-right: 0;
}

.run-strip span,
.coverage-copy span {
  color: var(--ink-3);
  font-size: 11px;
}

.run-strip strong {
  overflow: hidden;
  font-size: 12.5px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.coverage-block {
  display: grid;
  gap: 8px;
  margin-bottom: 16px;
}

.coverage-copy {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
}

.coverage-block small {
  color: var(--ink-3);
  font-size: 11px;
}

.scheduler-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(360px, 1.15fr);
  gap: 14px;
}

.detail-block {
  min-width: 0;
  padding: 15px;
  border: 1px solid var(--rule);
  border-radius: 4px;
}

.detail-block h3 {
  margin-bottom: 11px;
}

.detail-list {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 18px;
  margin: 0;
}

.detail-list > div {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
  padding: 7px 0;
  border-bottom: 1px solid var(--rule);
  font-size: 12px;
}

.detail-list dt {
  color: var(--ink-3);
}

.detail-list dd {
  min-width: 0;
  margin: 0;
  overflow: hidden;
  text-align: right;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.recalc-block p {
  margin: -2px 0 12px;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.6;
}

.recalc-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 12px;
}

.recalc-fields label {
  display: grid;
  gap: 5px;
  min-width: 0;
}

.recalc-fields label > span {
  color: var(--ink-3);
  font-size: 11px;
}

.recalc-fields :deep(.el-date-editor) {
  width: 100%;
}

.result-note {
  display: grid;
  gap: 2px;
  margin-top: 12px;
  padding: 9px 11px;
  border-left: 2px solid var(--down);
  background: var(--wash);
  font-size: 11.5px;
}

.result-note span {
  color: var(--ink-3);
}

.policy-panel {
  max-width: 780px;
}

.policy-status {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 16px 0;
  border-top: 1px solid var(--rule);
  border-bottom: 1px solid var(--rule);
}

.policy-status > div {
  display: grid;
  gap: 4px;
}

.policy-status span {
  color: var(--ink-3);
  font-size: 12px;
}

.policy-status strong {
  font-size: 18px;
}

.policy-meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 24px;
  margin: 14px 0;
}

.policy-meta > div {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 0;
  border-bottom: 1px solid var(--rule);
  font-size: 12px;
}

.policy-meta dt {
  color: var(--ink-3);
}

.policy-meta dd {
  margin: 0;
  font-family: "Cascadia Mono", Consolas, monospace;
}

.empty-state {
  padding: 30px 12px;
  color: var(--ink-3);
  text-align: center;
}

.mobile-user-list {
  display: none;
}

.dialog-context,
.audit-detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 11px 12px;
  border: 1px solid var(--rule);
  border-radius: 4px;
  background: var(--wash);
}

.dialog-context > div,
.audit-detail-head > div {
  display: grid;
  gap: 2px;
}

.dialog-context span,
.audit-detail-head span {
  color: var(--ink-3);
  font-size: 11px;
}

.dialog-context strong,
.audit-detail-head strong {
  font-size: 13px;
}

.dialog-impact {
  margin: 12px 0 16px;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.7;
}

.modal-form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 14px;
}

.modal-form-grid :deep(.el-input-number) {
  width: 100%;
}

.delete-warning {
  display: flex;
  gap: 11px;
  padding: 13px;
  border: 1px solid rgba(174, 53, 41, 0.35);
  border-radius: 4px;
  background: rgba(174, 53, 41, 0.06);
}

.delete-warning .el-icon {
  flex: none;
  margin-top: 1px;
  color: var(--up);
}

.delete-warning strong {
  color: var(--up);
}

.delete-warning p {
  margin: 4px 0 0;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.65;
}

.audit-detail-head {
  justify-content: flex-start;
  margin-bottom: 14px;
}

.audit-detail-head > div {
  min-width: 130px;
}

.audit-json-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.audit-json-grid section {
  min-width: 0;
}

.audit-json-grid h3 {
  margin-bottom: 7px;
  color: var(--ink-3);
}

.audit-json-grid pre {
  min-height: 180px;
  max-height: 360px;
  margin: 0;
  padding: 12px;
  overflow: auto;
  border: 1px solid var(--rule);
  border-radius: 4px;
  background: #f7f7f2;
  color: var(--ink-2);
  font: 11px/1.6 "Cascadia Mono", Consolas, monospace;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.mt {
  margin-top: 14px;
}

@media (max-width: 1100px) {
  .admin-split,
  .scheduler-grid {
    grid-template-columns: 1fr;
  }

  .toolbar-hint {
    width: 100%;
    margin-left: 0;
  }
}

@media (max-width: 760px) {
  .admin-header {
    align-items: flex-start;
  }

  .header-actions {
    width: 100%;
    justify-content: space-between;
  }

  .admin-snapshot {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .snapshot-item:nth-child(2) {
    border-right: 0;
  }

  .snapshot-item:nth-child(-n + 2) {
    border-bottom: 1px solid var(--rule);
  }

  .admin-panel {
    padding: 14px;
  }

  .panel-heading {
    align-items: flex-start;
    flex-direction: column;
    gap: 8px;
  }

  .admin-toolbar > :deep(.el-input),
  .admin-toolbar > :deep(.el-select) {
    width: 100%;
  }

  .admin-table-wrap {
    display: none;
  }

  .mobile-user-list {
    display: block;
    border-top: 1px solid var(--rule);
  }

  .mobile-user-row {
    padding: 13px 0;
    border-bottom: 1px solid var(--rule);
  }

  .mobile-user-head {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 12px;
  }

  .mobile-user-head > div {
    display: grid;
    gap: 1px;
  }

  .mobile-user-meta {
    display: grid;
    gap: 3px;
    margin: 9px 0;
    color: var(--ink-3);
    font-size: 11.5px;
  }

  .mobile-user-row .row-actions {
    justify-content: flex-start;
  }

  .run-strip {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .run-strip > div:nth-child(2) {
    border-right: 0;
  }

  .run-strip > div:nth-child(-n + 2) {
    border-bottom: 1px solid var(--rule);
  }

  .detail-list,
  .recalc-fields,
  .policy-meta,
  .modal-form-grid,
  .audit-json-grid {
    grid-template-columns: 1fr;
  }

  .audit-detail-head {
    align-items: flex-start;
    flex-direction: column;
  }
}

@media (max-width: 480px) {
  .admin-snapshot {
    grid-template-columns: 1fr;
  }

  .snapshot-item {
    border-right: 0;
    border-bottom: 1px solid var(--rule);
  }

  .snapshot-item:last-child {
    border-bottom: 0;
  }

  .refresh-copy {
    max-width: 180px;
  }

  .policy-status {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
