import type { ApiFetchInit } from '@/lib/cowatch/api-fetch'

/**
 * 클린챗 설정(SPEC-FDH-240-cleanbot-ui §5.2) — 입장 때 읽고, 스위치는 화면 먼저 바꾼 뒤 저장하며, 저장에
 * 실패하면 되돌린다. 정본은 서버 값이고 기기 사이 실시간 동기화는 없다(LD-6).
 */

type ApiFetch = (
  target: 'core' | 'cowatch',
  path: string,
  init?: ApiFetchInit,
) => Promise<Response>

const PATH = '/v1/chat/settings/cleanbot'
const LOAD_TIMEOUT_MS = 5_000
const SAVE_TIMEOUT_MS = 10_000

/** 응답이 `{"enabled": boolean}`이면 그 값, 아니면 null(오류와 같이 다룬다). */
async function readEnabled(
  request: ApiFetch,
  timeoutMs: number,
  init: ApiFetchInit = {},
): Promise<boolean | null> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  try {
    const response = await request('cowatch', PATH, {
      ...init,
      signal: controller.signal,
    })
    if (!response.ok) return null
    const body: unknown = await response.json()
    return typeof body === 'object' &&
      body !== null &&
      'enabled' in body &&
      typeof body.enabled === 'boolean'
      ? body.enabled
      : null
  } catch {
    return null
  } finally {
    clearTimeout(timer)
  }
}

export function createCleanbotSetting(request: ApiFetch) {
  let value = true
  let busy = false
  let failed = false
  let version = 0
  const changeListeners = new Set<(enabled: boolean) => void>()
  const listeners = new Set<() => void>()

  const notify = () => {
    version++
    listeners.forEach((listener) => listener())
  }
  const setValue = (next: boolean) => {
    value = next
    changeListeners.forEach((listener) => listener(next))
  }

  return {
    value: (): boolean => value,
    busy: (): boolean => busy,
    failed: (): boolean => failed,
    version: (): number => version,

    subscribe(listener: () => void): () => void {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },

    /** 값이 바뀔 때마다 — ChatStore.setCleanbot에 잇는다. */
    onChange(listener: (enabled: boolean) => void): () => void {
      changeListeners.add(listener)
      return () => changeListeners.delete(listener)
    },

    /** 입장 때 한 번. 응답 전·실패 때는 켜짐이다. 실패해도 안내하지 않는다. */
    async load() {
      busy = true
      notify()
      const enabled = await readEnabled(request, LOAD_TIMEOUT_MS)
      if (enabled !== null) setValue(enabled)
      busy = false
      notify()
    },

    async toggle() {
      if (busy) return
      const previous = value
      setValue(!previous)
      failed = false
      busy = true
      notify()
      const saved = await readEnabled(request, SAVE_TIMEOUT_MS, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ enabled: !previous }),
      })
      if (saved === null) {
        setValue(previous)
        failed = true
      }
      busy = false
      notify()
    },

    dismissFailure() {
      if (!failed) return
      failed = false
      notify()
    },
  }
}

export type CleanbotSetting = ReturnType<typeof createCleanbotSetting>
