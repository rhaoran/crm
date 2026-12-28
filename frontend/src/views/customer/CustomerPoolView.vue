<template>
  <section class="pool-page">
    <header class="pool-header">
      <div><h1>公海池</h1><p>共 <strong>{{ stats.total.toLocaleString() }}</strong> 个客户 <span>·</span> 本周领取 <strong>{{ stats.weeklyClaimed }}</strong> 个</p></div>
      <div class="pool-toolbar">
        <el-input v-model="keyword" placeholder="搜索公司名称 / 法人 / 手机号" clearable class="pool-search" aria-label="搜索公海客户" @keyup.enter="search" @clear="search">
          <template #prefix><span class="material-symbols-outlined">search</span></template>
        </el-input>
        <el-button :type="showFilters ? 'primary' : 'default'" plain @click="showFilters = !showFilters"><span class="material-symbols-outlined">filter_list</span>筛选</el-button>
        <el-button type="primary" :disabled="!canClaim || selected.length === 0 || loading || !!error" :loading="claiming" @click="claim(selected.map(row => row.customerId))">领取客户{{ selected.length ? ` (${selected.length})` : '' }}</el-button>
      </div>
    </header>
    <div v-if="showFilters" class="pool-filters">
      <el-input v-model="filters.industry" placeholder="所属行业（精确匹配）" clearable />
      <el-input v-model="filters.region" placeholder="地区名称或行政区划编码" clearable />
      <el-select v-model="filters.intentLevel" placeholder="意向等级" clearable><el-option label="高意向" value="high" /><el-option label="中意向" value="medium" /><el-option label="低意向" value="low" /></el-select>
      <el-input v-model="filters.source" placeholder="客户来源（精确匹配）" clearable />
      <el-button type="primary" @click="search">查询</el-button><el-button @click="reset">重置</el-button>
    </div>
    <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" class="pool-error"><el-button link type="primary" @click="load">重新加载</el-button></el-alert>
    <div class="pool-table">
      <el-table ref="tableRef" v-loading="loading" :data="rows" row-key="customerId" @selection-change="onSelectionChange">
        <el-table-column type="selection" width="44" :selectable="() => canClaim && !claiming" />
        <el-table-column label="公司名称" min-width="240"><template #default="{ row }"><div class="company-cell"><span class="company-icon material-symbols-outlined">domain</span><span class="company-name">{{ row.companyName }}</span></div></template></el-table-column>
        <el-table-column prop="legalRepresentative" label="法人" min-width="90"><template #default="{ row }">{{ row.legalRepresentative || '—' }}</template></el-table-column>
        <el-table-column label="联系方式" min-width="140"><template #default="{ row }">{{ row.phone || '—' }}</template></el-table-column>
        <el-table-column label="统一社会信用代码" min-width="190"><template #default="{ row }"><span class="credit-code">{{ row.creditCode || '—' }}</span></template></el-table-column>
        <el-table-column label="所属行业" min-width="120"><template #default="{ row }">{{ row.industry || '—' }}</template></el-table-column>
        <el-table-column label="所属地区" min-width="150"><template #default="{ row }">{{ regionText(row) }}</template></el-table-column>
        <el-table-column label="意向等级" min-width="100"><template #default="{ row }"><span v-if="intentLabels[row.intentLevel || '']" class="intent-badge" :class="`intent-${row.intentLevel}`">{{ intentLabels[row.intentLevel] }}</span><span v-else>—</span></template></el-table-column>
        <el-table-column label="客户来源" min-width="110"><template #default="{ row }">{{ row.source || '—' }}</template></el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button
              type="primary"
              size="small"
              class="disabled:opacity-60"
              :disabled="!canClaim || claiming || loading || !!error"
              @click="claim([row.customerId])"
            >
              领取
            </el-button>
          </template>
        </el-table-column>
        <template #empty><div class="pool-empty"><span class="material-symbols-outlined">inventory_2</span><p>{{ error ? '数据加载失败，请重试' : keyword || hasFilters ? '没有找到符合条件的客户' : '暂无可领取客户' }}</p></div></template>
      </el-table>
    </div>
    <footer class="pool-footer"><span>共 {{ total.toLocaleString() }} 条 <span v-if="selected.length">· 已选 {{ selected.length }} 条</span></span><el-pagination v-model:current-page="page" v-model:page-size="limit" :total="total" :page-sizes="[10, 20, 50, 100]" layout="sizes, prev, pager, next" background @current-change="load" @size-change="search" /></footer>
    <p v-if="!canClaim" class="pool-note">当前账号可查看公海客户，领取需要客户编辑权限。</p>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { ElTable } from 'element-plus'
import { claimPoolCustomers, getPoolStatistics, queryPoolCustomers } from '@/api/customerPool'
import type { PoolCustomer } from '@/api/customerPool'
import { useUserStore } from '@/stores/user'
import { APP_EVENT, appEvents } from '@/utils/events'

const userStore = useUserStore()
const canClaim = computed(() => userStore.hasPermission('customer:edit'))
const keyword = ref('')
const filters = reactive({ industry: '', source: '', intentLevel: '', region: '' })
const hasFilters = computed(() => Object.values(filters).some(Boolean))
const showFilters = ref(false)
const page = ref(1)
const limit = ref(20)
const total = ref(0)
const stats = reactive({ total: 0, weeklyClaimed: 0 })
const rows = ref<PoolCustomer[]>([])
const selected = ref<PoolCustomer[]>([])
const loading = ref(false)
const claiming = ref(false)
const error = ref('')
const tableRef = ref<InstanceType<typeof ElTable>>()
const intentLabels: Record<string, string> = { high: '高意向', medium: '中意向', low: '低意向' }
let requestId = 0
let searchTimer: ReturnType<typeof setTimeout> | undefined
function onSelectionChange(value: PoolCustomer[]) { selected.value = value }
// No address dictionary is shipped in this project; show the saved address, falling back to codes without inventing names.
function regionText(row: PoolCustomer) {
  return row.address || [row.provinceCode, row.cityCode, row.districtCode].filter(Boolean).join(' · ') || '—'
}
async function load() {
  const id = ++requestId
  loading.value = true
  error.value = ''
  selected.value = []
  tableRef.value?.clearSelection()
  try {
    const [result, statistics] = await Promise.all([
      queryPoolCustomers({ page: page.value, limit: limit.value, keyword: keyword.value.trim(), ...filters }),
      getPoolStatistics()
    ])
    if (id !== requestId) return
    total.value = Number(result.totalRow)
    Object.assign(stats, statistics)
    if (page.value > 1 && (page.value - 1) * limit.value >= total.value) {
      page.value = Math.max(1, Math.ceil(total.value / limit.value))
      await load()
      return
    }
    rows.value = result.list || []
  } catch {
    if (id === requestId) { rows.value = []; error.value = '公海客户加载失败，请检查服务后重试' }
  } finally { if (id === requestId) loading.value = false }
}
function search() { clearTimeout(searchTimer); page.value = 1; void load() }
function reset() { keyword.value = ''; Object.assign(filters, { industry: '', source: '', intentLevel: '', region: '' }); search() }
watch(keyword, () => { clearTimeout(searchTimer); searchTimer = setTimeout(search, 350) })
async function claim(ids: string[]) {
  if (!ids.length || claiming.value || !canClaim.value) return
  try { await ElMessageBox.confirm(`确认将选中的 ${ids.length} 个客户领取到自己名下？`, '领取客户', { confirmButtonText: '确认领取', cancelButtonText: '取消', type: 'warning' }) } catch { return }
  claiming.value = true
  try {
    const count = await claimPoolCustomers(ids)
    appEvents.emit(APP_EVENT.CUSTOMER_LIST_REFRESH)
    ElMessage.success(`成功领取 ${count} 个客户`)
  } catch {
    // The shared request interceptor displays the business error; reload resolves stale selections.
  } finally { claiming.value = false; await load() }
}
onMounted(load)
onUnmounted(() => { clearTimeout(searchTimer); requestId++ })
</script>

<style scoped>
/* Keep the pool consistently light, including Element Plus controls in a dark app shell. */
.pool-page {
  --wk-bg-surface: #fff;
  --wk-text-primary: #0f172a;
  --wk-input-bg: #f8fafc;
  --wk-input-border: #e2e8f0;
  --wk-input-border-hover: #cbd5e1;
  --wk-input-border-focus: #60a5fa;
  --wk-input-shadow: 0 1px 2px rgb(15 23 42 / 0.04);
  --wk-input-focus-shadow: 0 0 0 3px rgb(59 130 246 / 0.12);
  --el-bg-color: #fff;
  --el-bg-color-page: #f8fafc;
  --el-fill-color: #f1f5f9;
  --el-fill-color-light: #f8fafc;
  --el-fill-color-lighter: #f8fafc;
  --el-fill-color-blank: #fff;
  --el-fill-color-dark: #e2e8f0;
  --el-text-color-primary: #0f172a;
  --el-text-color-regular: #475569;
  --el-text-color-secondary: #64748b;
  --el-text-color-placeholder: #94a3b8;
  --el-text-color-disabled: #94a3b8;
  --el-border-color: #e2e8f0;
  --el-border-color-light: #e8edf4;
  --el-border-color-lighter: #eef2f6;
  --el-disabled-bg-color: #f8fafc;
  --el-disabled-text-color: #94a3b8;
  --el-disabled-border-color: #e2e8f0;
  padding: 32px;
  min-height: 100%;
  color: #0f172a;
  background: #f9fbfb;
}
.pool-header { display: flex; align-items: center; justify-content: space-between; gap: 24px; margin-bottom: 24px; }
h1 { font-size: 24px; font-weight: 700; margin: 0 0 8px; }
.pool-header p, .pool-footer, .pool-note { font-size: 13px; color: #64748b; }
.pool-header p span { margin: 0 9px; }.pool-header strong { font-weight: 500; }
.pool-toolbar { display: flex; align-items: center; gap: 10px; }.pool-toolbar :deep(.el-button + .el-button) { margin-left: 0; }
.pool-search { width: 290px; }.pool-toolbar .material-symbols-outlined { font-size: 18px; margin-right: 4px; }
.pool-toolbar :deep(.el-input__wrapper) { background: #f1f5f9; box-shadow: none; border: 1px solid #e2e8f0; border-radius: 9px; }.pool-toolbar :deep(.el-button) { border-radius: 9px; height: 36px; }
.pool-filters { display: flex; flex-wrap: wrap; gap: 12px; padding: 16px; margin-bottom: 20px; background: var(--wk-bg-surface, #fff); border: 1px solid #e2e8f0; border-radius: 12px; }.pool-filters :deep(.el-input), .pool-filters :deep(.el-select) { width: 200px; }
.pool-table { border: 1px solid #e8edf4; border-radius: 14px; overflow: hidden; background: var(--wk-bg-surface, #fff); }
.pool-table :deep(.el-table) { --el-table-bg-color: #fff; --el-table-tr-bg-color: #fff; --el-table-row-hover-bg-color: #f1f5f9; --el-table-current-row-bg-color: #eff6ff; --el-table-header-bg-color: #f8fafc; --el-table-header-text-color: #94a3b8; --el-table-text-color: #475569; --el-table-border-color: #eef2f6; font-size: 13px; }
.pool-table :deep(th.el-table__cell) { font-weight: 400; height: 45px; font-size: 12px; }.pool-table :deep(td.el-table__cell) { height: 59px; }.pool-table :deep(.el-table__inner-wrapper::before) { display: none; }
.company-cell { display: flex; gap: 10px; align-items: center; }.company-icon { background: #f1f5f9; border-radius: 7px; padding: 5px; color: #94a3b8; font-size: 17px; }.company-name { color: var(--wk-text-primary, #0f172a); font-weight: 500; }.credit-code { font-size: 12px; color: #64748b; }
.intent-badge { display: inline-block; padding: 3px 7px; border-radius: 5px; font-size: 12px; white-space: nowrap; }.intent-high { background: #fff1f2; color: #ef4444; }.intent-medium { background: #fffbeb; color: #d97706; }.intent-low { background: #f1f5f9; color: #64748b; }
.pool-footer { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding-top: 20px; }.pool-empty { padding: 48px 0; }.pool-empty .material-symbols-outlined { font-size: 32px; color: #94a3b8; }.pool-error { margin-bottom: 16px; }.pool-note { margin-top: 18px; }
@media (max-width: 900px) { .pool-page { padding: 20px 16px; }.pool-header { align-items: flex-start; flex-direction: column; gap: 18px; }.pool-toolbar { width: 100%; flex-wrap: wrap; }.pool-search { flex: 1; min-width: 210px; }.pool-footer { align-items: flex-start; flex-direction: column; }.pool-footer :deep(.el-pagination) { flex-wrap: wrap; gap: 8px; } }
</style>
