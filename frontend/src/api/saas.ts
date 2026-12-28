import { get, post, put } from '@/utils/request'
import type { PageResult } from '@/types/api'

export interface Tenant {
  tenantId: string
  tenantCode: string
  name: string
  status: 'active' | 'suspended'
  expired: boolean
  planCode: string
  seatLimit: number
  storageLimitBytes: string
  expiresAt: string | null
  createTime: string
}

export interface SaasPlan {
  planCode: string
  name: string
  seatLimit: number
  storageLimitBytes: string
}

export interface CurrentTenant {
  tenant: Tenant
  usedSeats: string
  usedStorageBytes: string
}

export interface TenantQuery {
  page: number
  limit: number
  keyword?: string
  status?: Tenant['status'] | 'expired'
}

interface TenantSettings {
  name: string
  planCode: string
  seatLimit: number
  storageLimitBytes: number
  expiresAt: string | null
}

export interface TenantCreate extends TenantSettings {
  tenantCode: string
  adminUsername: string
  adminPassword: string
  adminName: string
}

export interface TenantUpdate extends TenantSettings {
  status: Tenant['status']
}

export const getCurrentTenant = () => get<CurrentTenant>('/saas/current')
export const getSaasPlans = () => get<SaasPlan[]>('/saas/plans')
export const queryTenants = (params: TenantQuery) => get<PageResult<Tenant>>('/saas/tenants/page', { params })
export const createTenant = (data: TenantCreate) => post<Tenant>('/saas/tenants', data)
export const updateTenant = (id: string, data: TenantUpdate) => put<Tenant>(`/saas/tenants/${id}`, data)
