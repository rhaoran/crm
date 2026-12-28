<template>
  <el-dialog v-model="visible" title="成交审批" width="720px" :fullscreen="isMobile">
    <div v-loading="loading" class="min-h-24 space-y-3">
      <el-button v-if="loadFailed" @click="loadPending">重新加载</el-button>
      <el-empty v-else-if="!rows.length && !loading" description="暂无待审批的成交申请" :image-size="64" />
      <article
        v-for="row in rows"
        :key="row.approvalId"
        class="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 p-4"
      >
        <div class="min-w-0 space-y-1">
          <p class="break-words font-semibold text-slate-900">{{ row.companyName }}</p>
          <p class="text-xs text-slate-500">{{ row.applicantName }} · {{ row.submittedAt?.replace('T', ' ').slice(0, 16) }}</p>
          <button
            type="button"
            class="break-all text-left text-sm text-primary hover:underline"
            @click="downloadContract(row)"
          >{{ row.contractName }}</button>
        </div>
        <div class="flex flex-wrap gap-2">
          <el-button size="small" :disabled="!!reviewing" @click="review(row, false)">驳回</el-button>
          <el-button size="small" type="primary" :loading="reviewing === row.approvalId" :disabled="!!reviewing" @click="review(row, true)">通过</el-button>
        </div>
      </article>
      <el-pagination
        v-if="total > pageSize"
        v-model:current-page="page"
        :page-size="pageSize"
        :total="total"
        layout="prev, pager, next"
        @current-change="loadPending"
      />
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { downloadCustomerContract, listPendingCustomerCloseApprovals, reviewCustomerCloseApproval } from '@/api/customer'
import { useResponsive } from '@/composables/useResponsive'
import type { CustomerCloseApproval } from '@/types/customer'
import { appEvents, APP_EVENT } from '@/utils/events'

const visible = defineModel<boolean>({ required: true })
const { isMobile } = useResponsive()
const rows = ref<CustomerCloseApproval[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const loading = ref(false)
const loadFailed = ref(false)
const reviewing = ref('')
let loadId = 0

async function loadPending() {
  const id = ++loadId
  loading.value = true
  loadFailed.value = false
  try {
    const result = await listPendingCustomerCloseApprovals(page.value)
    if (id !== loadId) return
    total.value = Number(result.totalRow)
    pageSize.value = Number(result.pageSize)
    const lastPage = Math.max(1, Math.ceil(total.value / pageSize.value))
    if (page.value > lastPage) {
      page.value = lastPage
      await loadPending()
      return
    }
    rows.value = result.list
  } catch {
    if (id === loadId) {
      rows.value = []
      loadFailed.value = true
    }
  } finally {
    if (id === loadId) loading.value = false
  }
}

async function downloadContract(row: CustomerCloseApproval) {
  try {
    await downloadCustomerContract(row)
  } catch {
    ElMessage.error('合同下载失败，请刷新后重试')
  }
}

async function review(row: CustomerCloseApproval, approved: boolean) {
  if (reviewing.value) return
  let note = ''
  try {
    if (approved) {
      await ElMessageBox.confirm(`确认通过「${row.companyName}」的成交申请？`, '审批通过', {
        confirmButtonText: '通过',
        cancelButtonText: '取消'
      })
    } else {
      const result = await ElMessageBox.prompt(`驳回「${row.companyName}」的成交申请`, '驳回申请', {
        inputPlaceholder: '可填写驳回原因',
        inputValidator: value => !value || value.trim().length <= 500 || '原因不能超过 500 字',
        confirmButtonText: '驳回',
        cancelButtonText: '取消'
      })
      note = result.value?.trim() || ''
    }
  } catch {
    return
  }
  reviewing.value = row.approvalId
  try {
    await reviewCustomerCloseApproval(row.approvalId, approved, note)
    ElMessage.success(approved ? '审批通过，客户已成交' : '成交申请已驳回')
    if (approved) {
      appEvents.emit(APP_EVENT.CUSTOMER_LIST_REFRESH)
      appEvents.emit(APP_EVENT.CUSTOMER_DETAIL_REFRESH, { customerId: row.customerId, source: 'closeApproval' })
    }
  } catch {
    // The request interceptor displays the server message.
  } finally {
    reviewing.value = ''
    await loadPending()
  }
}

watch(visible, open => {
  if (open) {
    page.value = 1
    void loadPending()
  }
})
</script>
