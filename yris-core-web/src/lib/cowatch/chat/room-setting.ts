import type { ApiFetchInit } from '@/lib/cowatch/api-fetch'

/**
 * 방 설정의 입장 알림 스위치(SPEC-FDH-237-join-ui §3.3) — 클린챗 `createCleanbotSetting`과 같은 모양이다.
 * 다만 기기에 두지 않고 「방 설정」을 열 때마다 읽는다. 조회·저장이 실패하면 마지막으로 서버가 확인한 값(조회
 * 실패면 켬)으로 되돌리고 실패 문구를 띄운다.
 */

type ApiFetch = (
  target: 'core' | 'cowatch',
  path: string,
  init?: ApiFetchInit,
) => Promise<Response>

const LOAD_TIMEOUT_MS = 5_000
const SAVE_TIMEOUT_MS = 10_000

/** 응답이 `{"joinNotice": boolean}`이면 그 값, 아니면 null(오류와 같이 다룬다). */
async function readJoinNotice(
  request: ApiFetch,
  path: string,
  timeoutMs: number,
  init: ApiFetchInit = {},
): Promise<boolean | null> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  try {
    const response = await request('cowatch', path, {
      ...init,
      signal: controller.signal,
    })
    if (!response.ok) return null
    const body: unknown = await response.json()
    return typeof body === 'object' &&
      body !== null &&
      'joinNotice' in body &&
      typeof body.joinNotice === 'boolean'
      ? body.joinNotice
      : null
  } catch {
    return null
  } finally {
    clearTimeout(timer)
  }
}

export function createJoinNoticeSetting(request: ApiFetch, roomId: string) {
  const path = `/v1/rooms/${encodeURIComponent(roomId)}/chat-settings`
  let value = true
  let confirmed = true
  let busy = false
  let failed = false
  let version = 0
  // 조회마다 올린다 — 닫았다 다시 연 뒤 도착한 앞 응답은 버린다(§8).
  let loadSeq = 0
  const listeners = new Set<() => void>()

  const notify = () => {
    version++
    listeners.forEach((listener) => listener())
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

    /** 「방 설정」을 열 때마다. 응답 전에는 스위치를 비활성으로 둔다. */
    async load() {
      const seq = ++loadSeq
      busy = true
      failed = false
      notify()
      const joinNotice = await readJoinNotice(request, path, LOAD_TIMEOUT_MS)
      if (seq !== loadSeq) return
      confirmed = joinNotice ?? true
      value = confirmed
      failed = joinNotice === null
      busy = false
      notify()
    },

    async toggle() {
      if (busy) return
      const next = !value
      value = next
      failed = false
      busy = true
      notify()
      const saved = await readJoinNotice(request, path, SAVE_TIMEOUT_MS, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ joinNotice: next }),
      })
      if (saved === null) failed = true
      else confirmed = saved
      value = confirmed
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

export type JoinNoticeSetting = ReturnType<typeof createJoinNoticeSetting>
