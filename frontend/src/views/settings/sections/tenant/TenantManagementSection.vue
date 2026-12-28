<template>
  <div class="space-y-4 md:space-y-6">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h2 class="text-xl font-bold text-slate-900 md:text-2xl">{{ title }}</h2>
        <p class="mt-1 text-sm text-slate-500" :class="{ 'max-md:hidden': canManage }">
          {{ canManage ? '管理租户的服务状态、套餐与资源额度' : '查看本企业的服务期限与资源用量。租户变更请联系平台管理员。' }}
        </p>
      </div>
      <div class="flex items-center gap-3">
        <slot />
        <button
          v-if="canManage"
          class="flex items-center gap-2 rounded-xl bg-primary px-3 py-2 text-sm font-bold text-white shadow-lg shadow-primary/20 transition-colors hover:bg-primary/90 disabled:opacity-50 md:px-5 md:py-2.5 md:text-base"
          :disabled="!plans.length"
          @click="openDialog()"
        >
          <span class="material-symbols-outlined wk-plus-button-icon" aria-hidden="true">add</span>
          新增租户
        </button>
      </div>
    </div>

    <section
      v-loading="loading"
      class="min-h-[112px] rounded-2xl border border-slate-200 bg-white p-5 shadow-sm md:p-6"
      aria-label="当前租户"
    >
      <div v-if="loadFailed" class="flex items-center justify-center gap-2 py-3 text-sm text-slate-500">
        租户信息加载失败
        <button class="tenant-action" @click="loadCurrent">重试</button>
      </div>
      <div v-else-if="current" class="grid grid-cols-2 items-center gap-5 xl:grid-cols-4">
        <div class="min-w-0">
          <div class="mb-1 flex flex-wrap items-center gap-2">
            <span class="text-xs font-bold text-slate-500">当前租户</span>
            <span class="rounded-md bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-600">
              {{ planName(current.tenant.planCode) }}
            </span>
          </div>
          <h3 class="break-all font-bold text-slate-900">{{ current.tenant.name }}</h3>
          <p class="mt-1 break-all text-xs text-slate-500">企业编码 {{ current.tenant.tenantCode }}</p>
        </div>
        <div>
          <p class="mb-2 text-xs font-bold text-slate-500">服务到期时间</p>
          <p class="text-sm font-semibold text-slate-900">{{ current.tenant.expiresAt || '长期有效' }}</p>
        </div>
        <div v-for="item in usage" :key="item.label" class="min-w-0">
          <p class="mb-2 text-xs font-bold text-slate-500">{{ item.label }}</p>
          <p class="mb-2 text-sm text-slate-500">
            <strong class="text-slate-900">{{ item.used }}</strong> / {{ item.limit }}
          </p>
          <el-progress
            :percentage="item.percent"
            :show-text="false"
            :stroke-width="5"
            :color="item.percent >= 90 ? '#d97706' : 'var(--wk-primary)'"
          />
        </div>
      </div>
    </section>

    <template v-if="canManage">
      <section class="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm" aria-label="租户列表">
        <div class="flex gap-2 border-b border-slate-100 bg-slate-50/50 p-3 md:gap-3 md:p-4">
          <el-input
            v-model="keyword"
            class="min-w-0 flex-1"
            size="large"
            :prefix-icon="Search"
            :placeholder="isMobile ? '搜索名称或编码' : '搜索租户名称或企业编码'"
            aria-label="搜索租户名称或企业编码"
            maxlength="120"
            clearable
            @input="scheduleSearch"
            @keyup.enter="loadPage(1)"
          />
          <el-select
            v-model="status"
            class="!w-28 md:!w-32"
            size="large"
            aria-label="租户状态"
            placeholder="全部状态"
            :empty-values="[null, undefined]"
            @change="loadPage(1)"
          >
            <el-option label="全部状态" value="" />
            <el-option label="已启用" value="active" />
            <el-option label="已停用" value="suspended" />
            <el-option label="已到期" value="expired" />
          </el-select>
        </div>

        <div v-loading="loadingList" class="min-h-[144px] overflow-x-auto">
          <table class="tenant-table w-full text-left text-sm text-slate-600 max-md:block">
            <thead class="hidden border-b border-slate-100 text-slate-500 md:table-header-group">
              <tr>
                <th>租户名称 / 企业编码</th>
                <th>套餐</th>
                <th>状态</th>
                <th>席位上限</th>
                <th>存储上限</th>
                <th>服务到期时间</th>
                <th class="text-right">操作</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-slate-100 max-md:block">
              <tr
                v-for="tenant in tenants"
                :key="tenant.tenantId"
                class="grid grid-cols-2 items-center gap-3 p-4 hover:bg-slate-50 max-md:relative md:table-row"
              >
                <td class="col-span-2 min-w-0 max-md:pr-12 md:min-w-[172px] md:max-w-xs">
                  <div class="flex items-center gap-2">
                    <span class="break-all font-semibold text-slate-900">{{ tenant.name }}</span>
                    <span
                      v-if="tenant.tenantId === userStore.userInfo?.tenantId"
                      class="shrink-0 rounded bg-slate-100 px-1.5 py-0.5 text-xs text-slate-500"
                    >当前</span>
                  </div>
                  <span class="mt-1 block break-all text-xs text-slate-500">{{ tenant.tenantCode }}</span>
                </td>
                <td>{{ planName(tenant.planCode) }}</td>
                <td class="max-md:text-right">
                  <span v-if="tenant.status === 'suspended'" class="status bg-rose-500/10 text-rose-700 dark:text-rose-300">已停用</span>
                  <span v-else-if="tenant.expired" class="status bg-amber-500/10 text-amber-700 dark:text-amber-300">已到期</span>
                  <span v-else class="status bg-emerald-500/10 text-emerald-700 dark:text-emerald-300">已启用</span>
                </td>
                <td><span class="md:hidden">席位上限 </span>{{ tenant.seatLimit }}</td>
                <td class="max-md:text-right"><span class="md:hidden">存储上限 </span>{{ storage(tenant.storageLimitBytes) }}</td>
                <td class="max-md:col-span-2">
                  <span class="md:hidden">服务到期时间 </span>{{ tenant.expiresAt || '长期有效' }}
                </td>
                <td class="text-right max-md:absolute max-md:right-4 max-md:top-3">
                  <button class="tenant-action" :disabled="!plans.length" @click="openDialog(tenant)">编辑</button>
                </td>
              </tr>
            </tbody>
          </table>
          <div v-if="!loadingList && !tenants.length" class="py-12 text-center text-sm text-slate-500">
            <template v-if="listFailed">
              租户列表加载失败
              <button class="tenant-action" @click="loadPage(page)">重试</button>
            </template>
            <template v-else>
              未找到匹配的租户
              <button v-if="keyword || status" class="tenant-action" @click="resetSearch">清空筛选</button>
            </template>
          </div>
        </div>
        <div class="flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 bg-slate-50/50 py-4 pl-5 pr-16">
          <span class="text-sm text-slate-500">共 {{ total }} 个租户</span>
          <el-pagination
            background
            layout="prev, pager, next"
            :pager-count="5"
            :page-size="pageSize"
            :total="total"
            :current-page="page"
            @current-change="loadPage"
          />
        </div>
      </section>
      <TenantDialog
        v-if="dialogOpen"
        :tenant="editing"
        :plans="plans"
        @closed="dialogOpen = false"
        @saved="handleSaved"
      />
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Search } from '@element-plus/icons-vue'
import {
  getCurrentTenant, getSaasPlans, queryTenants,
  type CurrentTenant, type SaasPlan, type Tenant, type TenantQuery
} from '@/api/saas'
import { useEnterpriseStore } from '@/stores/enterprise'
import { useUserStore } from '@/stores/user'
import { useResponsive } from '@/composables/useResponsive'
import TenantDialog from './TenantDialog.vue'

withDefaults(defineProps<{ title?: string }>(), { title: '租户管理' })

const userStore = useUserStore()
const enterpriseStore = useEnterpriseStore()
const { isMobile } = useResponsive()
const canManage = computed(() => userStore.userInfo?.platformAdmin === true)
const current = ref<CurrentTenant>()
const plans = ref<SaasPlan[]>([])
const loading = ref(false)
const loadFailed = ref(false)
const tenants = ref<Tenant[]>([])
const keyword = ref('')
const status = ref<TenantQuery['status'] | ''>('')
const page = ref(1)
const pageSize = 15
const total = ref(0)
const loadingList = ref(false)
const listFailed = ref(false)
const dialogOpen = ref(false)
const editing = ref<Tenant>()
let searchTimer: ReturnType<typeof setTimeout> | undefined
let requestId = 0

function planName(code: string) {
  return plans.value.find(plan => plan.planCode === code)?.name || code
}

function storage(bytes: string) {
  const value = Number(bytes)
  if (value > 0 && value < 1024 ** 3) return `${Math.ceil(value / 1024 ** 2)} MB`
  return `${Number((value / 1024 ** 3).toFixed(2))} GB`
}

const usage = computed(() => {
  if (!current.value) return []
  const { tenant, usedSeats, usedStorageBytes } = current.value
  return [
    {
      label: '员工席位',
      used: usedSeats,
      limit: tenant.seatLimit,
      percent: Math.min(100, Number(usedSeats) / tenant.seatLimit * 100)
    },
    {
      label: '存储用量',
      used: storage(usedStorageBytes),
      limit: storage(tenant.storageLimitBytes),
      percent: Math.min(100, Number(usedStorageBytes) / Number(tenant.storageLimitBytes) * 100)
    }
  ]
})

async function loadCurrent() {
  loading.value = true
  loadFailed.value = false
  try {
    const [info, available] = await Promise.all([getCurrentTenant(), getSaasPlans()])
    current.value = info
    plans.value = available
  } catch {
    loadFailed.value = true
  } finally {
    loading.value = false
  }
}

function scheduleSearch() {
  clearTimeout(searchTimer)
  searchTimer = setTimeout(() => loadPage(1), 300)
}

function resetSearch() {
  keyword.value = ''
  status.value = ''
  void loadPage(1)
}

async function loadPage(next: number) {
  if (!canManage.value) return
  clearTimeout(searchTimer)
  const id = ++requestId
  loadingList.value = true
  listFailed.value = false
  try {
    const result = await queryTenants({
      page: next, limit: pageSize, keyword: keyword.value.trim() || undefined, status: status.value || undefined
    })
    if (id !== requestId) return
    total.value = Number(result.totalRow)
    const last = Math.max(1, Math.ceil(total.value / pageSize))
    if (next > last) {
      void loadPage(last)
      return
    }
    page.value = next
    tenants.value = result.list
  } catch {
    if (id !== requestId) return
    tenants.value = []
    total.value = 0
    listFailed.value = true
  } finally {
    if (id === requestId) loadingList.value = false
  }
}

function openDialog(tenant?: Tenant) {
  editing.value = tenant
  dialogOpen.value = true
}

function handleSaved(tenant: Tenant) {
  if (!editing.value) {
    resetSearch()
    return
  }
  if (userStore.userInfo?.tenantId === tenant.tenantId) {
    if (current.value) current.value.tenant = tenant
    if (editing.value.name !== tenant.name) {
      userStore.setUserInfo({ ...userStore.userInfo, tenantName: tenant.name })
      void enterpriseStore.loadConfig({ force: true })
    }
  }
  void loadPage(page.value)
}

onMounted(() => {
  void loadCurrent()
  void loadPage(1)
})
onBeforeUnmount(() => clearTimeout(searchTimer))
</script>

<style scoped>
.tenant-table th,
.tenant-table td:not(:first-child) {
  white-space: nowrap;
}

.status {
  @apply inline-flex rounded-full px-2.5 py-1 text-xs font-semibold;
}

.tenant-action {
  @apply px-1 py-1.5 text-sm font-semibold text-primary hover:underline disabled:opacity-50;
}

@media (min-width: 768px) {
  .tenant-table th,
  .tenant-table td {
    @apply px-5 py-3;
  }
}
</style>
