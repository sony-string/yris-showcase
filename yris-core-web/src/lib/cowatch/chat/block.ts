import { z } from 'zod'
import type { ApiFetchInit } from '@/lib/cowatch/api-fetch'
import type { Row } from '@/lib/cowatch/chat/chat-store'
import type { BlockResult } from '@/lib/cowatch/chat/report'

/**
 * 사용자 차단(SPEC-FDH-243-block-ui §3.1) — 패널 메모리의 차단 목록과 표시 단계 필터.
 *
 * 목록은 패널을 열 때 한 번 받고(LD-4), 차단 성공 때만 스스로 더한다. 받기 전에는 채팅을 그리지 않는다
 * — 차단한 사람의 메시지가 잠깐이라도 보이지 않게(LD-5).
 */

type ApiFetch = (
  target: 'core' | 'cowatch',
  path: string,
  init?: ApiFetchInit,
) => Promise<Response>

export interface BlockHttp {
  list(signal: AbortSignal): Promise<{ status: number; body: unknown }>
  /**
   * `roomId`는 차단한 방 — 서버가 차단 목록에 그 방에서 보이던 이름을 남긴다. 이 칸을 모르거나 값의 꼴이
   * 틀리면 서버가 무시할 뿐 차단은 그대로 되고, 응답은 같다.
   */
  put(
    userId: string,
    roomId: string,
    signal: AbortSignal,
  ): Promise<{ status: number }>
}

export function createBlockHttp(request: ApiFetch): BlockHttp {
  return {
    async list(signal) {
      const response = await request('cowatch', '/v1/blocked-users', { signal })
      const body: unknown = response.ok ? await response.json() : null
      return { status: response.status, body }
    },
    async put(userId, roomId, signal) {
      const response = await request(
        'cowatch',
        `/v1/blocked-users/${encodeURIComponent(userId)}`,
        {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ roomId }),
          signal,
        },
      )
      return { status: response.status }
    },
  }
}

const listSchema = z.object({ userIds: z.array(z.string()) })

const REQUEST_TIMEOUT_MS = 10_000
const RETRY_MS = 5_000

export type BlockState = 'loading' | 'retrying' | 'ready'

/** 요청 하나를 10초로 끊는다 — 응답이 없어 「불러오는 중」·「차단」 비활성이 끝나지 않는 것을 막는다. */
async function withTimeout<T>(run: (signal: AbortSignal) => Promise<T>) {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS)
  try {
    return await run(controller.signal)
  } finally {
    clearTimeout(timer)
  }
}

/**
 * `start()`로 불러오기를 시작하고 `dispose()`로 멈춘다. 멈춘 뒤 도착한 응답은 버린다. React StrictMode의
 * 두 번 실행(start → dispose → start)에도 맞게 `start()`는 다시 부를 수 있다.
 */
export function createBlockStore(http: BlockHttp) {
  let blocked: ReadonlySet<string> = new Set()
  let state: BlockState = 'loading'
  let epoch = 0
  let retry: ReturnType<typeof setTimeout> | undefined
  let version = 0
  const listeners = new Set<() => void>()

  const notify = () => {
    version++
    listeners.forEach((listener) => listener())
  }

  async function load(run: number) {
    let ok = false
    try {
      const { status, body } = await withTimeout((signal) => http.list(signal))
      if (run !== epoch) return
      const parsed = status === 200 ? listSchema.safeParse(body) : null
      if (parsed?.success) {
        blocked = new Set(parsed.data.userIds)
        state = 'ready'
        ok = true
        notify()
      }
    } catch {
      // 네트워크 실패·시간 초과 — 아래에서 다시 시도한다.
    }
    if (ok || run !== epoch) return
    if (state !== 'retrying') {
      state = 'retrying'
      notify()
    }
    retry = setTimeout(() => void load(run), RETRY_MS)
  }

  return {
    start() {
      if (state === 'ready') return
      epoch++
      void load(epoch)
    },

    dispose() {
      epoch++
      clearTimeout(retry)
    },

    state: (): BlockState => state,

    /** React `useSyncExternalStore`용 — 상태·목록이 바뀔 때마다 늘어난다. */
    version: (): number => version,

    isBlocked: (userId: string): boolean => blocked.has(userId),

    onChange(listener: () => void): () => void {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },

    /** 확인 없이 차단한다. 안내 문구는 부른 쪽(확인 모달·신고 모달)이 결과로 고른다. */
    async block(userId: string, roomId: string): Promise<BlockResult> {
      const run = epoch
      let result: BlockResult = 'failed'
      try {
        const { status } = await withTimeout((signal) =>
          http.put(userId, roomId, signal),
        )
        result = status === 200 ? 'blocked' : status === 409 ? 'full' : 'failed'
      } catch {
        result = 'failed'
      }
      if (result === 'blocked' && run === epoch) {
        blocked = new Set([...blocked, userId])
        notify()
      }
      return result
    },
  }
}

export type BlockStore = ReturnType<typeof createBlockStore>

/** 표시 목록 — 차단한 사람의 메시지 행만 뺀다. 알림 줄은 남는다. ChatStore 행은 지우지 않는다. */
export function visibleRows(
  rows: Row[],
  isBlocked: (userId: string) => boolean,
): Row[] {
  return rows.filter(
    (row) =>
      row.kind !== 'message' ||
      !('userId' in row.message) ||
      !isBlocked(row.message.userId),
  )
}
