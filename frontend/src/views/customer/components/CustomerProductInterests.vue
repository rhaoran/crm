<template>
  <section
    class="bg-white py-4"
    :class="embedded ? 'border-t border-slate-100' : 'rounded-xl border border-slate-200 px-4 shadow-sm'"
    aria-label="产品意向"
  >
    <div class="mb-2 flex items-center justify-between gap-2">
      <h3 class="flex items-center gap-2 text-sm font-bold text-slate-900">
        <span class="inline-flex size-6 items-center justify-center rounded-md bg-slate-600 text-white">
          <WkIcon name="application" :size="14" />
        </span>
        产品意向
      </h3>
      <el-button
        v-if="canEdit"
        size="small"
        type="primary"
        :disabled="!hasChanges"
        :loading="saving"
        @click="save"
      >
        保存
      </el-button>
    </div>
    <el-checkbox-group
      v-model="selected"
      class="flex flex-col items-start"
      :disabled="!canEdit || saving"
      aria-label="意向产品"
    >
      <el-checkbox
        v-for="option in options"
        :key="option.value"
        :value="option.value"
        class="!mr-0"
      >
        {{ option.label }}
      </el-checkbox>
    </el-checkbox-group>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { updateCustomerProductInterests } from '@/api/customer'
import type { CustomerProductInterest } from '@/types/customer'

const props = defineProps<{
  customerId: string
  interests?: CustomerProductInterest[]
  canEdit: boolean
  embedded: boolean
}>()
const emit = defineEmits<{ saved: [customerId: string, interests: CustomerProductInterest[]] }>()

const options: { value: CustomerProductInterest; label: string }[] = [
  { value: 'digital_implementation', label: '数字化系统落地' },
  { value: 'digital_integration', label: '数字化系统集成' },
  { value: 'private_deployment', label: '企业私有化部署' },
  { value: 'industry_agent', label: '行业通用智能体' },
  { value: 'agent_delivery', label: 'Agent 项目落地' },
  { value: 'custom_ai_employee', label: '定制 AI 数字员工' }
]
const selected = ref<CustomerProductInterest[]>([])
const saving = ref(false)
const hasChanges = computed(() => {
  const saved = props.interests ?? []
  return selected.value.length !== saved.length || selected.value.some(value => !saved.includes(value))
})

watch(() => props.interests?.join(','), () => {
  selected.value = [...(props.interests ?? [])]
}, { immediate: true })

async function save() {
  if (!props.canEdit || !hasChanges.value || saving.value) return
  saving.value = true
  try {
    const interests = await updateCustomerProductInterests(props.customerId, selected.value)
    emit('saved', props.customerId, interests)
    ElMessage.success('产品意向已保存')
  } catch {
    // The request interceptor shows the error. Keep the selection available for retry.
  } finally {
    saving.value = false
  }
}
</script>
