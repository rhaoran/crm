export type SettingsMainTab = 'team' | 'role' | 'system' | 'tenant'

export type SystemSettingsTab =
  | 'enterprise'
  | 'api'
  | 'agent'
  | 'storage'
  | 'customField'

export interface SettingsTabItem<T extends string> {
  value: T
  label: string
}
