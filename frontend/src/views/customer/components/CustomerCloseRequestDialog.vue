<template>
  <el-dialog
    :model-value="!!customer"
    title="申请成交"
    width="460px"
    :fullscreen="isMobile"
    :close-on-click-modal="false"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    @update:model-value="closeDialog"
  >
    <div v-loading="loading" class="min-h-24 space-y-4">
      <p class="font-semibold text-slate-900">{{ customer?.companyName }}</p>
      <el-alert
        v-if="approval?.status === 'pending'"
        title="合同已提交，等待 admin 审批"
        :description="approval.contractName"
        type="info"
        :closable="false"
        show-icon
      />
      <el-button v-else-if="loadFailed" @click="loadApproval">重新加载</el-button>
      <template v-else-if="!loading">
        <el-alert
          v-if="approval?.status === 'rejected' || approval?.status === 'cancelled'"
          :title="approval.status === 'rejected' ? '上次申请已驳回，可重新提交' : '上次申请已失效，可重新提交'"
          :description="approval.reviewNote"
          type="warning"
          :closable="false"
          show-icon
        />
        <p class="text-sm text-slate-600">上传客户合同后提交申请，admin 审批通过后客户状态将更新为「已成交」。</p>
        <label class="block space-y-2 text-sm font-medium text-slate-700">
          <span>客户合同</span>
          <input
            type="file"
            accept=".pdf,.doc,.docx,.png,.jpeg,.jpg"
            :disabled="submitting"
            class="block w-full rounded-lg border border-slate-200 p-2 text-sm"
            @change="selectContract"
          />
          <span class="block text-xs font-normal text-slate-500">PDF、Word、PNG 或 JPG，最多 25 MB</span>
        </label>
      </template>
    </div>
    <template #footer>
      <el-button :disabled="submitting" @click="customer = null">关闭</el-button>
      <el-button
        v-if="approval?.status !== 'pending'"
        type="primary"
        :loading="submitting"
        :disabled="loading || loadFailed || !contract"
        @click="submit"
      >提交审批</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getLatestCustomerCloseApproval, submitCustomerCloseApproval } from '@/api/customer'
import { useResponsive } from '@/composables/useResponsive'
import type { CustomerCloseApproval } from '@/types/customer'

const customer = defineModel<{ customerId: string; companyName: string } | null>({ required: true })
const { isMobile } = useResponsive()
const contract = ref<File>()
const approval = ref<CustomerCloseApproval | null>(null)
const loading = ref(false)
const loadFailed = ref(false)
const submitting = ref(false)

function closeDialog(visible: boolean) {
  if (!visible) customer.value = null
}

async function loadApproval() {
  const selection = customer.value
  if (!selection) return
  approval.value = null
  contract.value = undefined
  loading.value = true
  loadFailed.value = false
  try {
    const result = await getLatestCustomerCloseApproval(selection.customerId)
    if (customer.value === selection) approval.value = result
  } catch {
    if (customer.value === selection) loadFailed.value = true
  } finally {
    if (customer.value === selection) loading.value = false
  }
}

function selectContract(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  contract.value = undefined
  if (!file) return
  if (!file.size || file.size > 25 * 1024 * 1024) {
    input.value = ''
    ElMessage.warning('请选择非空且不超过 25 MB 的合同')
    return
  }
  contract.value = file
}

async function submit() {
  if (!customer.value || !contract.value || submitting.value) return
  submitting.value = true
  try {
    approval.value = await submitCustomerCloseApproval(customer.value.customerId, contract.value)
    ElMessage.success('成交申请已提交，等待 admin 审批')
  } catch {
    // The request interceptor displays the server message.
  } finally {
    submitting.value = false
  }
}

watch(customer, () => { void loadApproval() })
</script>
