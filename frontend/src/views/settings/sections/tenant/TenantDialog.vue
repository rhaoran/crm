<template>
  <el-dialog
    v-model="visible"
    :title="tenant ? '编辑租户' : '新增租户'"
    width="620px"
    top="6vh"
    class="wk-dialog--flush"
    :fullscreen="isMobile"
    append-to-body
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    :show-close="!saving"
    @closed="emit('closed')"
  >
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-position="top"
      autocomplete="off"
      :disabled="saving"
      class="grid gap-x-5 sm:grid-cols-2"
      @submit.prevent
    >
      <el-form-item label="租户名称" prop="name">
        <el-input v-model="form.name" :maxlength="tenant ? 120 : 100" placeholder="请输入企业名称" />
      </el-form-item>
      <el-form-item label="企业编码" prop="tenantCode">
        <el-input
          v-model="form.tenantCode"
          :disabled="!!tenant"
          maxlength="48"
          placeholder="用于登录，创建后不可修改"
        />
      </el-form-item>

      <template v-if="!tenant">
        <el-form-item label="管理员姓名" prop="adminName">
          <el-input v-model="form.adminName" maxlength="64" placeholder="请输入姓名" />
        </el-form-item>
        <el-form-item label="管理员账号" prop="adminUsername">
          <el-input v-model="form.adminUsername" maxlength="64" placeholder="请输入登录账号" />
        </el-form-item>
        <el-form-item label="管理员初始密码" prop="adminPassword" class="sm:col-span-2">
          <el-input
            v-model="form.adminPassword"
            type="password"
            show-password
            autocomplete="new-password"
            placeholder="请输入 8–72 位密码"
          />
        </el-form-item>
      </template>

      <el-form-item label="服务套餐" prop="planCode">
        <el-select v-model="form.planCode" @change="applyPlan">
          <el-option v-for="plan in plans" :key="plan.planCode" :label="plan.name" :value="plan.planCode" />
        </el-select>
      </el-form-item>
      <el-form-item label="服务到期时间" prop="expiresAt">
        <el-date-picker
          v-model="form.expiresAt"
          type="datetime"
          value-format="YYYY-MM-DD HH:mm:ss"
          placeholder="留空为长期有效"
          class="!w-full"
          clearable
        />
      </el-form-item>
      <el-form-item label="员工席位上限" prop="seatLimit">
        <el-input-number v-model="form.seatLimit" :min="1" :max="1000000" :precision="0" class="!w-full" />
      </el-form-item>
      <el-form-item label="存储上限（GB）" prop="storageGb">
        <el-input-number v-model="form.storageGb" :min="0.01" :max="1000000" :precision="2" class="!w-full" />
      </el-form-item>
      <p class="text-xs text-slate-500 sm:col-span-2">切换套餐会带入默认额度，可单独调整席位和存储上限。</p>

      <el-form-item v-if="tenant" label="租户状态" prop="status" class="!mb-0 mt-4 sm:col-span-2">
        <el-radio-group v-model="form.status">
          <el-radio value="active">启用</el-radio>
          <el-radio value="suspended" :disabled="isCurrent">停用</el-radio>
        </el-radio-group>
        <span v-if="isCurrent" class="ml-3 text-xs text-slate-500">当前租户不可停用</span>
        <span v-else-if="tenant.expired" class="text-xs text-amber-700">服务已到期，请延长或清空到期时间后启用。</span>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">{{ tenant ? '保存' : '确认开通' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { createTenant, updateTenant, type SaasPlan, type Tenant } from '@/api/saas'
import { useResponsive } from '@/composables/useResponsive'
import { useUserStore } from '@/stores/user'
import { isRequestErrorHandled } from '@/utils/requestError'

const props = defineProps<{ tenant?: Tenant; plans: SaasPlan[] }>()
const emit = defineEmits<{ saved: [tenant: Tenant]; closed: [] }>()
const { isMobile } = useResponsive()
const isCurrent = props.tenant?.tenantId === useUserStore().userInfo?.tenantId
const visible = ref(true)
const saving = ref(false)
const formRef = ref<FormInstance>()
const gb = 1024 ** 3
const initial = props.tenant ?? props.plans.find(plan => plan.planCode === 'standard') ?? props.plans[0]
const form = reactive({
  name: props.tenant?.name ?? '',
  tenantCode: props.tenant?.tenantCode ?? '',
  adminName: '',
  adminUsername: 'admin',
  adminPassword: '',
  planCode: initial.planCode,
  status: props.tenant?.status ?? 'active',
  seatLimit: initial.seatLimit,
  storageGb: Number(initial.storageLimitBytes) / gb,
  expiresAt: props.tenant?.expiresAt ?? null
})

const rules: FormRules = {
  name: [{ required: true, whitespace: true, message: '请输入租户名称', trigger: 'blur' }],
  tenantCode: [{
    required: true, pattern: /^[a-z][a-z0-9-]{2,47}$/,
    message: '3–48 位小写字母、数字或连字符，以字母开头', trigger: 'blur'
  }],
  adminUsername: [{ required: true, whitespace: true, message: '请输入管理员账号', trigger: 'blur' }],
  adminName: [{ required: true, whitespace: true, message: '请输入管理员姓名', trigger: 'blur' }],
  adminPassword: [{ required: true, whitespace: true, min: 8, max: 72, message: '请输入 8–72 位密码', trigger: 'blur' }],
  planCode: [{ required: true, message: '请选择套餐', trigger: 'change' }],
  seatLimit: [{ required: true, type: 'integer', min: 1, message: '请输入席位上限', trigger: 'blur' }],
  storageGb: [{ required: true, type: 'number', min: 0.01, message: '请输入存储上限', trigger: 'blur' }]
}

function applyPlan(code: string) {
  const plan = props.plans.find(item => item.planCode === code)
  if (!plan) return
  form.seatLimit = plan.seatLimit
  form.storageGb = Number(plan.storageLimitBytes) / gb
}

async function save() {
  if (saving.value || !await formRef.value?.validate().catch(() => false)) return
  if (props.tenant?.status === 'active' && form.status === 'suspended') {
    const confirmed = await ElMessageBox.confirm(
      `停用后，「${props.tenant.name}」的所有员工将无法继续使用系统，已有数据会保留。`,
      '确认停用租户？',
      { confirmButtonText: '确认停用', cancelButtonText: '取消', type: 'warning' }
    ).then(() => true, () => false)
    if (!confirmed) return
  }

  saving.value = true
  try {
    const settings = {
      name: form.name.trim(),
      planCode: form.planCode,
      seatLimit: form.seatLimit,
      storageLimitBytes: Math.round(form.storageGb * gb),
      expiresAt: form.expiresAt || null
    }
    const result = props.tenant
      ? await updateTenant(props.tenant.tenantId, { ...settings, status: form.status })
      : await createTenant({
          ...settings,
          tenantCode: form.tenantCode,
          adminUsername: form.adminUsername.trim(),
          adminName: form.adminName.trim(),
          adminPassword: form.adminPassword
        })
    ElMessage.success(props.tenant ? '租户信息已保存' : `租户已开通，登录时请输入企业编码 ${result.tenantCode}`)
    visible.value = false
    emit('saved', result)
  } catch (error) {
    if (!isRequestErrorHandled(error)) ElMessage.error('保存租户失败，请稍后重试')
  } finally {
    saving.value = false
  }
}
</script>
