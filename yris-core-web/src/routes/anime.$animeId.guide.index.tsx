import { createFileRoute, notFound, redirect } from '@tanstack/react-router'
import { fetchLanding } from '@/api/reading-history'
import { ensureBootSession } from '@/lib/boot-session'
import { readingHistoryAdapter, type EpisodeRef } from '@/lib/reading-history'
import { useAuthStore } from '@/stores/auth-store'

/** 이력이 전혀 없을 때의 하한 — 비로그인·미선택 기본 노출 = 1화(domain.md §0). */
const FIRST_EPISODE: EpisodeRef = { season: 1, episode: 1 }

/**
 * 착지 리다이렉트 전용 **index 라우트** (SPEC-FDH-7-guide-shell — FR-6 · ARCH §6 LD-9).
 *
 * index인 이유: dot-네이밍에서 `anime.$animeId.guide.tsx`는 정규형 라우트의 부모 레이아웃이 되어
 * 이 beforeLoad가 자식 매치에도 돌고 redirect가 무한 루프가 된다(실측 2026-07-30). index는
 * `/anime/{id}/guide` 정확 일치에만 매치된다.
 *
 * 판정 규칙을 재구현하지 않는다: 로그인은 서버 `landing`(최근 조회 → 진행도 폴백을 서버가
 * 조립), 비로그인은 로컬 어댑터가 같은 모양을 준다. 어느 입력도 없거나 실패하면 1화다 —
 * 착지는 편의 기능이라 실패가 열람을 막지 않는다(NFR-4와 같은 방향).
 */
export const Route = createFileRoute('/anime/$animeId/guide/')({
  beforeLoad: async ({ params, search }) => {
    const animeId = Number(params.animeId)
    if (!Number.isInteger(animeId) || animeId <= 0) throw notFound()

    await ensureBootSession(search.auth === undefined)
    const target = await resolveLanding(animeId)
    throw redirect({
      to: '/anime/$animeId/guide/$season/$episode',
      params: {
        animeId,
        season: target.season,
        episode: target.episode,
      },
      // 이 착지를 거쳐 들어온 가이드 요청임을 이용 기록에 남긴다.
      state: { guideEntry: 'resume_redirect' },
    })
  },
})

async function resolveLanding(animeId: number): Promise<EpisodeRef> {
  try {
    if (useAuthStore.getState().accessToken) {
      return (await fetchLanding(animeId)) ?? FIRST_EPISODE
    }
    return readingHistoryAdapter.landing(animeId) ?? FIRST_EPISODE
  } catch {
    // 착지 입력 조회 실패 → 1화(케이스 7). 정규형 도착 후의 조회 실패는 그쪽 errorComponent 몫.
    return FIRST_EPISODE
  }
}
