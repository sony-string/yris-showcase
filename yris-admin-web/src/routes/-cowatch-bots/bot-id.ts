import { ApiError } from '@/lib/fetch-client'

/** 봇 번호 — 감독이 발급한 UUID(8-4-4-4-12 16진수). 그 밖은 서버에 묻지 않는다(없는 페이지, §3.1). */
export const BOT_ID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/** 상세 조회 404 `cowatch-bot-not-found` — 지웠거나 봇 서버가 다시 시작됐다. */
export function isBotNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.type === 'cowatch-bot-not-found'
}
