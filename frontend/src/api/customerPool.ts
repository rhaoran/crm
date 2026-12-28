import { get, post } from '@/utils/request'
import type { PageResult } from '@/types/api'

export interface PoolCustomer {
  customerId: string
  companyName: string
  legalRepresentative?: string
  phone?: string
  creditCode?: string
  industry?: string
  address?: string
  provinceCode?: string
  cityCode?: string
  districtCode?: string
  intentLevel?: string
  source?: string
}
export interface PoolQuery {
  page: number
  limit: number
  keyword?: string
  industry?: string
  source?: string
  intentLevel?: string
  region?: string
}
export const queryPoolCustomers = (query: PoolQuery): Promise<PageResult<PoolCustomer>> =>
  post('/customer/pool/queryPageList', query)
export const getPoolStatistics = (): Promise<{ total: number; weeklyClaimed: number }> =>
  get('/customer/pool/statistics')
export const claimPoolCustomers = (ids: string[]): Promise<number> => post('/customer/pool/claim', ids)
export const returnCustomerToPool = (customerId: string): Promise<void> =>
  post(`/customer/pool/return/${encodeURIComponent(customerId)}`)
