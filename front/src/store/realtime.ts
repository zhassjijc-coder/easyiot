import { create } from 'zustand'
import type { AlarmRecord, DeviceStatus, RealtimeData, TelemetryValue } from '@/types'

interface SnapshotVersion { epoch: number; revision: number; request: number; deviceId: number }

/** WebSocket 实时数据落地的全局 store */
interface RealtimeState {
  connected: boolean
  /** deviceId -> { propertyKey -> 最新值 } */
  telemetry: Record<number, Record<string, TelemetryValue>>
  /** deviceId -> 最新在线状态 */
  deviceStatus: Record<number, DeviceStatus>
  /** 实时推送的最新告警(最多保留 50 条) */
  alarms: AlarmRecord[]
  setConnected: (v: boolean) => void
  pushTelemetry: (deviceId: number, values: Record<string, TelemetryValue>) => void
  pushStatus: (deviceId: number, status: DeviceStatus) => void
  pushAlarm: (alarm: AlarmRecord) => void
  captureSnapshot: (deviceId: number) => SnapshotVersion
  applySnapshot: (deviceId: number, snapshot: RealtimeData, version: SnapshotVersion) => void
  reset: () => void
}

export const useRealtime = create<RealtimeState>((set) => {
  let epoch = 0
  let revision = 0
  let request = 0
  let telemetryVersions: Record<number, Record<string, number>> = {}
  let statusVersions: Record<number, number> = {}
  let clearedAt: Record<number, number> = {}
  let snapshotRequests: Record<number, number> = {}
  return {
  connected: false,
  telemetry: {},
  deviceStatus: {},
  alarms: [],
  setConnected: (v) => set({ connected: v }),
  pushTelemetry: (deviceId, values) =>
    set((state) => {
      if (state.deviceStatus[deviceId] === 'DISABLED') return state
      const version = ++revision
      telemetryVersions[deviceId] = { ...telemetryVersions[deviceId], ...Object.fromEntries(Object.keys(values).map(key => [key, version])) }
      return { telemetry: {
        ...state.telemetry,
        [deviceId]: { ...(state.telemetry[deviceId] || {}), ...values },
      } }
    }),
  pushStatus: (deviceId, status) =>
    set((state) => {
      statusVersions[deviceId] = ++revision
      const telemetry = { ...state.telemetry }
      if (status === 'DISABLED') { delete telemetry[deviceId]; clearedAt[deviceId] = revision }
      return { deviceStatus: { ...state.deviceStatus, [deviceId]: status }, telemetry }
    }),
  pushAlarm: (alarm) =>
    set((state) => {
      // 同一个记录处理后不会重新激活，避免并发推送的旧 ACTIVE 消息覆盖处理结果。
      if (alarm.status === 'ACTIVE' && state.alarms.some(existing => existing.id === alarm.id && existing.status === 'HANDLED')) return state
      return { alarms: [alarm, ...state.alarms.filter(existing => existing.id !== alarm.id)].slice(0, 50) }
    }),
  captureSnapshot: (deviceId) => {
    snapshotRequests[deviceId] = ++request
    return { epoch, revision, request, deviceId }
  },
  applySnapshot: (deviceId, snapshot, version) => set(state => {
    if (version.epoch !== epoch || version.deviceId !== deviceId || snapshotRequests[deviceId] !== version.request) return state
    const status = (statusVersions[deviceId] || 0) > version.revision ? state.deviceStatus[deviceId] : snapshot.status
    // Only fields received after this request take precedence over the HTTP snapshot.
    // A disable/enable cycle invalidates all values from a snapshot started before it.
    const values = (clearedAt[deviceId] || 0) > version.revision ? {} : { ...snapshot.values }
    for (const [key, value] of Object.entries(state.telemetry[deviceId] || {})) {
      if ((telemetryVersions[deviceId]?.[key] || 0) > version.revision) values[key] = value
    }
    const telemetry = { ...state.telemetry }
    if (status === 'DISABLED') delete telemetry[deviceId]
    else telemetry[deviceId] = values
    return { telemetry, deviceStatus: { ...state.deviceStatus, [deviceId]: status } }
  }),
  reset: () => {
    epoch++; revision = 0
    telemetryVersions = {}; statusVersions = {}; clearedAt = {}; snapshotRequests = {}
    set({ connected: false, telemetry: {}, deviceStatus: {}, alarms: [] })
  },
  }
})
