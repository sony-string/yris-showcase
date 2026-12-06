import { useEffect } from 'react'
import { useInfiniteQuery } from '@tanstack/react-query'
import { cowatchTitleSearchInfiniteOptions } from '@/api/cowatch-titles'
import type { AnimeCard } from '@/schemas/anime'
import { useLandingPosters } from './use-landing-posters'

/**
 * 같이보기 작품 목록을 몇 쪽까지 읽는가 — 한 쪽 20개, 운영은 38개(2쪽)다. 목록이 아무리 길어도 랜딩이
 * 끝없이 요청을 이어 가지 않게 막는다.
 */
const COWATCH_TITLE_PAGE_LIMIT = 5

export interface CatalogPosters {
  /** 가이드가 있는 작품(커버 있는 것만) 전부. 같이보기 목록에 있는 작품은 뒤로 미룬다. */
  guide: readonly AnimeCard[]
  /**
   * 같이보기 작품 목록에서 우리 작품과 이어진 것 — 우리 작품 id → 같이보기 작품 id(처음 것). 목록을 다 읽기
   * 전이거나 조회가 실패하면 `null`이다(갈래는 정적 장면 목록을 링크 없이 흘린다).
   */
  cowatchLinks: ReadonlyMap<number, number> | null
  isGuidePending: boolean
}

/**
 * 마무리 두 갈래의 작품 — 둘 다 서비스가 이미 쓰는 조회를 그대로 쓴다(신규 API 없음).
 *
 * - 가이드: 작품 목록(`GET /v1/anime`)에서 `hasViewableGuide`이고 커버가 있는 작품 전부.
 * - 같이보기: 같이보기 작품 목록(`GET /v1/cowatch/titles`) — `/cowatch` 방 만들기의 작품 자동완성이 여는
 *   목록과 같은 쿼리다. 다음 쪽이 있으면 `COWATCH_TITLE_PAGE_LIMIT`쪽까지 이어 읽고(우리 작품과 이어진
 *   작품이 뒤쪽에도 있다), 다 읽은 뒤에 우리 작품과 이어진 것(`animeId`)을 돌려준다 — 쪽마다 줄이 바뀌어
 *   출렁이지 않게. 다음 쪽 요청이 실패하면 거기까지 읽은 것으로 끝낸다(다시 조르지 않는다).
 *
 * 두 갈래 앞머리에 같은 작품이 겹쳐 서지 않도록 같이보기 목록에 있는 작품은 가이드 갈래에서 뒤로 미룬다.
 * 어느 쪽도 throw하지 않는다.
 */
export function useCatalogPosters(): CatalogPosters {
  const { withGuide, isPending: isAnimePending } = useLandingPosters()
  const titles = useInfiniteQuery({
    ...cowatchTitleSearchInfiniteOptions(''),
    throwOnError: false,
  })
  const pageCount = titles.data?.pages.length ?? 0
  const { hasNextPage, isFetchingNextPage, isFetchNextPageError } = titles
  const { fetchNextPage } = titles
  const isComplete =
    !hasNextPage ||
    pageCount >= COWATCH_TITLE_PAGE_LIMIT ||
    isFetchNextPageError

  useEffect(() => {
    if (isComplete || isFetchingNextPage) return
    void fetchNextPage()
  }, [isComplete, isFetchingNextPage, fetchNextPage])

  let cowatchLinks: Map<number, number> | null = null
  if (titles.data !== undefined && isComplete) {
    cowatchLinks = new Map()
    for (const page of titles.data.pages) {
      for (const title of page.items) {
        if (title.animeId === null || cowatchLinks.has(title.animeId)) continue
        cowatchLinks.set(title.animeId, title.cowatchTitleId)
      }
    }
  }

  const listed = cowatchLinks ?? new Map<number, number>()
  const withCover = withGuide.filter((anime) => anime.coverAssetUrl !== null)
  const guide = [
    ...withCover.filter((anime) => !listed.has(anime.animeId)),
    ...withCover.filter((anime) => listed.has(anime.animeId)),
  ]

  return { guide, cowatchLinks, isGuidePending: isAnimePending }
}
