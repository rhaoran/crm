<template>
  <main class="h-full overflow-auto bg-background-light p-4 md:p-6">
    <TenantManagementSection class="mx-auto max-w-6xl" title="企业与套餐">
      <el-button @click="$router.back()">返回</el-button>
    </TenantManagementSection>
  </main>
</template>

<script setup lang="ts">
import TenantManagementSection from '@/views/settings/sections/tenant/TenantManagementSection.vue'
</script>
