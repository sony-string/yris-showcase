import { create } from 'zustand'
import type { MemberSearchBy } from '@/schemas/members'

/**
 * 회원 목록의 검색 조건 (SPEC-FDH-294-admin-fe §3.1 · LD-7).
 *
 * 검색어는 회원 개인정보(이메일·회원 식별번호)라 화면 주소·history state·브라우저 저장소에 쓰지
 * 않는다. 대신 이 모듈 메모리에 둔다 — 라우트를 떠났다 와도 남고(상세에서 돌아오면 같은 검색·쪽),
 * 새로고침·새 탭에서는 기본 조건으로 시작하고, 세션이 끝나면 `endSession`이 비운다.
 *
 * `persist`를 쓰지 않는다(`conventions.md` §8).
 */

export interface MemberSearchCondition {
  by: MemberSearchBy
  q: string
  page: number
}

export const MEMBER_SEARCH_DEFAULTS: MemberSearchCondition = {
  by: 'nickname',
  q: '',
  page: 1,
}

interface MemberSearchState extends MemberSearchCondition {
  /** 검색 제출 — 앞뒤 공백을 빼고, 비면 기본 조건, 아니면 그 기준·검색어로 첫 쪽에 선다. */
  submit: (by: MemberSearchBy, q: string) => void
  /** 쪽만 바꾼다. 기준·검색어는 그대로다. */
  setPage: (page: number) => void
  /** 기본 조건으로 되돌린다. */
  reset: () => void
}

export const useMemberSearchStore = create<MemberSearchState>()((set) => ({
  ...MEMBER_SEARCH_DEFAULTS,
  submit: (by, q) => {
    const trimmed = q.trim()
    set(
      trimmed === ''
        ? MEMBER_SEARCH_DEFAULTS
        : { by, q: trimmed, page: MEMBER_SEARCH_DEFAULTS.page },
    )
  },
  setPage: (page) => set({ page }),
  reset: () => set(MEMBER_SEARCH_DEFAULTS),
}))
