import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import { readVisitorId, visitorIdHeaders } from '@/lib/visitor-id'
import { animeLikeSchema } from '@/schemas/anime-like'

/**
 * 작품 좋아요 (SPEC-FDH-401 §5·§9 · 짝: `schemas/anime-like.ts`, 목: `mocks/anime-like.ts`).
 *
 * 회원은 토큰으로, 비회원은 방문자 번호(쿠키 · `X-Yris-Visitor-Id`)로 가른다 — 가이드 요청과 같은 갈래다.
 * 비회원 좋아요는 로그인해도 계정으로 옮기지 않는다(SD-5)라 회원 요청에는 번호를 싣지 않는다. 누르기·취소는
 * 멱등이다.
 */

export type AnimeLikeScope = 'member' | 'visitor'

function likePath(animeId: number, scope: AnimeLikeScope) {
  return scope === 'member'
    ? `/v1/anime/${animeId}/like`
    : `/v1/visitors/anime/${animeId}/like`
}

export function animeLikeQueryOptions(animeId: number, scope: AnimeLikeScope) {
  return queryOptions({
    queryKey: ['anime-like', animeId, scope] as const,
    queryFn: async () => {
      // 방문자 번호가 없으면 누른 적이 없는 브라우저다 — 묻지 않는다.
      if (scope === 'visitor' && readVisitorId() === null) return false
      const body = await apiRequest(likePath(animeId, scope), {
        auth: scope === 'member',
        headers: scope === 'visitor' ? visitorIdHeaders() : undefined,
      })
      return animeLikeSchema.parse(body).liked
    },
  })
}

/** 누르기(PUT)·취소(DELETE) 한 건 — 성공은 204다. */
export async function saveAnimeLike(
  animeId: number,
  scope: AnimeLikeScope,
  liked: boolean,
): Promise<void> {
  await apiRequest(likePath(animeId, scope), {
    method: liked ? 'PUT' : 'DELETE',
    auth: scope === 'member',
    headers: scope === 'visitor' ? visitorIdHeaders() : undefined,
  })
}
