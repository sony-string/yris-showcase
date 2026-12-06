import { useMemo } from 'react'
import { useQuery } from '@tanstack/react-query'
import { animeListQueryOptions } from '@/api/anime'
import { useLanguage } from '@/hooks/use-language'
import type { Language } from '@/lib/i18n'
import type { AnimeCard } from '@/schemas/anime'

/**
 * 랜딩 포스터 조회 — 서비스가 이미 쓰는 작품 목록(`GET /v1/anime`)을 그대로 쓴다(신규 API 없음).
 *
 * 인증 스코프는 늘 `anon`이다. 랜딩은 이어보기(`recentView`)를 쓰지 않으므로, 로그인 확정 뒤
 * `member` 키로 한 번 더 부를 이유가 없다 — 라우트 loader의 미리 요청과 화면의 조회가 같은 키를 쓴다.
 * 랜딩 포스터 요청임을 헤더로 표시한다(키는 작품 목록 화면과 같다).
 */
export function landingPostersQueryOptions(lang: Language) {
  return animeListQueryOptions(lang, 'anon', '', 'landing')
}

export interface LandingPosters {
  /** 게시 작품 전부(응답 순서). 로딩 중·실패면 빈 배열이다. */
  items: readonly AnimeCard[]
  /** 볼 수 있는 가이드가 있는 작품만(`hasViewableGuide === true`). 커버 유무는 거르지 않는다. */
  withGuide: readonly AnimeCard[]
  /** 작품 id로 찾는다 — 없거나 아직 안 왔으면 undefined(자리표시를 그린다). */
  byId: (animeId: number) => AnimeCard | undefined
  isPending: boolean
  isError: boolean
}

const EMPTY: readonly AnimeCard[] = []

/**
 * 포스터 목록 — 실패해도 throw하지 않는다. 늦거나 실패하면 빈 목록이고, 데모는 토큰 색
 * 자리표시로 그대로 돈다.
 */
export function useLandingPosters(): LandingPosters {
  const lang = useLanguage()
  const { data, isPending, isError } = useQuery({
    ...landingPostersQueryOptions(lang),
    throwOnError: false,
  })

  const items = data?.items ?? EMPTY
  const byIdMap = useMemo(
    () => new Map(items.map((item) => [item.animeId, item])),
    [items],
  )
  const withGuide = useMemo(
    () => items.filter((item) => item.hasViewableGuide === true),
    [items],
  )

  function byId(animeId: number): AnimeCard | undefined {
    return byIdMap.get(animeId)
  }

  return { items, withGuide, byId, isPending, isError }
}
