import { z } from 'zod'
import {
  DEFAULT_LOBBY_SORT,
  LOBBY_SORTS,
  type LobbyFilters,
} from '@/api/cowatch-rooms'

/**
 * 로비 주소 쿼리 — 조건의 원천이다. 허용값이 아니면 조용히 기본값이 된다(서버에 400을 내지 않는다).
 *
 * 검색어는 앞뒤 공백을 걷고 NFC로 바꾼 뒤 1~50 코드 포인트만 받는다. 서버 길이 검사와 같은
 * 기준이라, 여기를 지난 값은 400이 나지 않는다.
 */

export const LOBBY_TITLE_MAX_LENGTH = 50

/** 검색어 정규화 — 앞뒤 공백 걷기 → NFC. 서버도 같은 순서로 길이를 잰다. */
export function normalizeLobbyTitle(value: string): string {
  return value.trim().normalize('NFC')
}

export function isLobbyTitleTooLong(normalized: string): boolean {
  return [...normalized].length > LOBBY_TITLE_MAX_LENGTH
}

export const lobbySearchSchema = z.object({
  visibility: z.enum(['public', 'private']).optional().catch(undefined),
  cowatchTitleId: z.coerce
    .number()
    .int()
    .positive()
    .optional()
    .catch(undefined),
  title: z
    .string()
    .transform((value) => {
      const normalized = normalizeLobbyTitle(value)
      return normalized === '' || isLobbyTitleTooLong(normalized)
        ? undefined
        : normalized
    })
    .optional()
    .catch(undefined),
  // 기본값(시청자 많은 순)은 주소에 적지 않는다 — 없으면 기본이다.
  sort: z.enum(LOBBY_SORTS).optional().catch(undefined),
  // 만들기 모달 — 주소 직접 진입(숫자)과 이동(문자열) 모두 1만 받는다.
  create: z.coerce.number().pipe(z.literal(1)).optional().catch(undefined),
  // 편성표 모달 — 만들기와 같은 규칙이다. 보기는 비회원도 된다.
  schedule: z.coerce.number().pipe(z.literal(1)).optional().catch(undefined),
})

export type LobbySearch = z.infer<typeof lobbySearchSchema>

export function toLobbyFilters(search: LobbySearch): LobbyFilters {
  return {
    visibility: search.visibility,
    cowatchTitleId: search.cowatchTitleId,
    title: search.title,
    sort: search.sort ?? DEFAULT_LOBBY_SORT,
  }
}

/** 조건이 걸려 있는지 — 정렬은 조건이 아니다(조건 초기화도 정렬은 남긴다). */
export function hasLobbyConditions(search: LobbySearch): boolean {
  return (
    search.visibility !== undefined ||
    search.cowatchTitleId !== undefined ||
    search.title !== undefined
  )
}

/**
 * 지금 주소에서 로비 조건만 골라낸다 — 방 주소로 가는 이동이 로비 조건을 그대로 싣는다(모달을 닫으면
 * 같은 로비로 돌아온다). 만들기 모달 키 같은 로비 밖 키는 빠진다.
 */
export function pickLobbySearch(search: unknown): LobbySearch {
  const { visibility, cowatchTitleId, title, sort } =
    lobbySearchSchema.parse(search)
  return { visibility, cowatchTitleId, title, sort }
}
