import { z } from 'zod'

/**
 * 어드민 회원 관리 계약 (짝: `api/members.ts` · 정본은 ARCH-FDH-294 §5).
 *
 * 성공 응답 셋은 전부 `strictObject`다 — 키 집합이 바뀌면 parse 에서 바로 터진다. 모르는 키가
 * 실려 오는 것(예: `birthDate`)이 곧 SD-3 밖 항목이 화면에 닿는 길이라, 그 응답은 그리지 않고
 * 영역 오류로 보인다(SPEC-FDH-294-admin-fe §3.2 · SC-3).
 *
 * 표시용 값 칸(닉네임·코드·시각·로그인 수단·이메일·사유·계정)은 `z.string()`만 쓴다 — 값 하나의
 * 모양 때문에 페이지 전체를 잃지 않는다. 식별 코드의 0 채움은 서버 몫이라 화면은 받은 문자열에
 * `#`만 붙인다.
 */

/** 검색 기준 셋(SD-2). 순서가 곧 기준 선택의 순서다. */
export const MEMBER_SEARCH_BYS = ['nickname', 'email', 'uid'] as const

export type MemberSearchBy = (typeof MEMBER_SEARCH_BYS)[number]

/** 목록 한 줄 — 칸은 넷뿐이다(SD-2). 이메일은 목록에 오지 않는다. */
export const memberRowSchema = z.strictObject({
  uid: z.string(),
  nickname: z.string(),
  nicknameCode: z.string(),
  joinedAt: z.string(),
})

/** 공용 PageResponse — `size`가 범위 줄과 쪽 나누기의 단위다. */
export const memberPageSchema = z.strictObject({
  items: z.array(memberRowSchema),
  page: z.number().int().positive(),
  size: z.number().int().positive(),
  totalCount: z.number().int().nonnegative(),
})

/** 어드민 닉네임 변경 기록 한 줄. 최근 순으로 온다. */
export const nicknameChangeSchema = z.strictObject({
  actorName: z.string(),
  changedAt: z.string(),
  beforeNickname: z.string(),
  beforeNicknameCode: z.string(),
  afterNickname: z.string(),
  afterNicknameCode: z.string(),
  reason: z.string(),
})

/** 상세 — SD-3 「보임」 여섯 항목과 변경 기록. `email`은 null이 아니다(ARCH §5 FE 소비 관점). */
export const memberDetailSchema = z.strictObject({
  uid: z.string(),
  nickname: z.string(),
  nicknameCode: z.string(),
  joinedAt: z.string(),
  provider: z.string(),
  email: z.string(),
  emailVerified: z.boolean(),
  nicknameChanges: z.array(nicknameChangeSchema),
})

/** 닉네임 변경 결과 — 새 닉네임과 새로 정해진 식별 코드 두 키뿐이다. */
export const nicknameChangeResultSchema = z.strictObject({
  nickname: z.string(),
  nicknameCode: z.string(),
})

export type MemberRow = z.infer<typeof memberRowSchema>
export type MemberPage = z.infer<typeof memberPageSchema>
export type NicknameChange = z.infer<typeof nicknameChangeSchema>
export type MemberDetail = z.infer<typeof memberDetailSchema>
export type NicknameChangeResult = z.infer<typeof nicknameChangeResultSchema>

/** 검색 본문 — 네 키를 늘 싣는다. 이 값이 그대로 조회 키다(SPEC §3.2). */
export interface MemberSearchRequest {
  by: MemberSearchBy
  q: string
  page: number
  size: number
}

/**
 * 변경 본문 — 네 키만 싣는다. `actorName`은 세션 값이라 서버가 채운다(ARCH §5).
 *
 * `expected*`는 확인 시점에 화면에 보이는 상세 응답 값이다(LD-3) — 그사이 바뀌었으면 409다.
 */
export interface NicknameChangeRequest {
  nickname: string
  reason: string
  expectedNickname: string
  expectedNicknameCode: string
}
