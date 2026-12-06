import { useSyncExternalStore } from 'react'
import { STORAGE_KEYS } from '@/lib/storage'

/**
 * 비회원 방문자 번호의 사본 (SPEC-FDH-12-fe-panel §5 「방문자 번호」 · SD-25).
 *
 * 정본은 core-api가 `/v1` 응답에 싣는 HttpOnly 쿠키다. FE는 만들지도 지우지도 않는다 — core-api
 * 응답의 `X-Yris-Visitor-Id`를 받아 적고(`rememberVisitorId`), 챗봇 · 가이드 요청에만 같은 이름의
 * 요청 헤더로 싣는다(`visitorIdHeaders`). 쿠키만 지워진 브라우저는 다음 core-api 응답의 새 번호로
 * 덮인다. 로그아웃 뒤에도 남는다.
 *
 * core-api가 사본과 다른 번호를 알려 오면(쿠키 발급 전에 쓰던 번호 · 쿠키만 지워진 브라우저) 덮이기 전 번호를 「넘겨줄 예전
 * 번호」로 둔다. 다음 가이드 요청이 그 번호를 헤더로 실어 보내면 core-api가 그 번호의 요청을 쿠키 번호로 넘겨받는다
 * (`withVisitorHandover`). 쿠키가 있으면 기록은 언제나 쿠키 번호로 한다.
 *
 * 저장소 접근이 막힌 환경(프라이빗 모드·용량 초과)에서는 번호를 메모리에 두어 지금 페이지가
 * 살아 있는 동안만 같은 번호를 쓴다.
 */

export const VISITOR_ID_HEADER = 'X-Yris-Visitor-Id'

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

let memoryVisitorId: string | null = null
let memoryPreviousVisitorId: string | null = null
const listeners = new Set<() => void>()

function notify(): void {
  listeners.forEach((listener) => listener())
}

/** 형식이 깨진 값은 없는 것과 같다 — 서버가 받지 않을 번호를 싣거나 적지 않는다. */
function normalize(value: string | null): string | null {
  return value !== null && UUID_PATTERN.test(value) ? value.toLowerCase() : null
}

export function readVisitorId(): string | null {
  try {
    const stored = normalize(
      window.localStorage.getItem(STORAGE_KEYS.visitorId),
    )
    // 읽기는 되는데 쓰기가 막힌 저장소(용량 초과)면 번호는 메모리에만 있다.
    return stored ?? memoryVisitorId
  } catch {
    return memoryVisitorId
  }
}

/**
 * core-api 응답 헤더의 번호를 적는다 — UUID가 아니면 버리고, 지금 값과 같으면 아무것도 하지 않는다. 다른 번호로 덮을 때는
 * 덮이는 번호를 넘겨줄 예전 번호로 둔다(이미 기다리는 번호가 있으면 그것을 지킨다).
 */
export function rememberVisitorId(raw: string | null): void {
  const next = normalize(raw)
  const current = readVisitorId()
  if (next === null || next === current) return
  if (current !== null && readPreviousVisitorId() === null) {
    memoryPreviousVisitorId = current
    writeKey(STORAGE_KEYS.previousVisitorId, current)
  }
  memoryVisitorId = next
  writeKey(STORAGE_KEYS.visitorId, next)
  notify()
}

export function readPreviousVisitorId(): string | null {
  try {
    const stored = normalize(
      window.localStorage.getItem(STORAGE_KEYS.previousVisitorId),
    )
    return stored ?? memoryPreviousVisitorId
  } catch {
    return memoryPreviousVisitorId
  }
}

function writeKey(key: string, value: string): void {
  try {
    window.localStorage.setItem(key, value)
  } catch {
    // 저장소가 막혀 있으면 메모리 값만 쓴다.
  }
}

function clearPreviousVisitorId(expected: string): void {
  if (readPreviousVisitorId() !== expected) return
  memoryPreviousVisitorId = null
  try {
    window.localStorage.removeItem(STORAGE_KEYS.previousVisitorId)
  } catch {
    // 저장소가 막혀 있으면 지울 것도 없다.
  }
}

/**
 * 가이드 요청 한 건 — 넘겨줄 예전 번호가 있으면 그 번호를, 없으면 지금 번호를 헤더로 싣는다. 예전 번호를 실은 요청이 성공하면
 * core-api가 넘겨받은 것이므로 비운다. 실패하면 남겨 다음 요청이 다시 싣는다.
 */
export async function withVisitorHandover<T>(
  send: (headers: Record<string, string>) => Promise<T>,
): Promise<T> {
  const previous = readPreviousVisitorId()
  const result = await send(
    previous === null ? visitorIdHeaders() : { [VISITOR_ID_HEADER]: previous },
  )
  if (previous !== null) clearPreviousVisitorId(previous)
  return result
}

/** 챗봇 · 가이드 요청에 싣는 헤더 조각 — 번호가 없으면 빈 객체다(core-api가 정해 준다). */
export function visitorIdHeaders(): Record<string, string> {
  const visitorId = readVisitorId()
  return visitorId === null ? {} : { [VISITOR_ID_HEADER]: visitorId }
}

/** 테스트 리셋 전용(`test/setup.ts`) — 앱 코드는 번호를 지우지 않는다. */
export function clearVisitorId(): void {
  memoryVisitorId = null
  memoryPreviousVisitorId = null
  try {
    window.localStorage.removeItem(STORAGE_KEYS.visitorId)
    window.localStorage.removeItem(STORAGE_KEYS.previousVisitorId)
  } catch {
    // 저장소가 막혀 있으면 지울 것도 없다.
  }
  notify()
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** 화면이 방문자 번호를 구독한다 — 번호가 생기거나 바뀌면 다시 그린다. */
export function useVisitorId(): string | null {
  return useSyncExternalStore(subscribe, readVisitorId)
}
