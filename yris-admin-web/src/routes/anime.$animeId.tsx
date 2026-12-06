import { Outlet, createFileRoute, notFound } from '@tanstack/react-router'
import { animeHeaderQueryOptions } from '@/api/anime'
import { WorkspaceTabs } from '@/components/WorkspaceTabs'

/**
 * 작품 워크스페이스 레이아웃 (ARCH-FDH-134 LD-1).
 *
 * 탭바를 소유하고 자식 라우트 14개를 `<Outlet/>`에 갈아 끼운다 — 탭 전환이 탭바를
 * 언마운트하지 않는 이유가 이 구조다(NFR-2).
 *
 * ⚠ **`beforeLoad`를 두지 않는다.** dot-네이밍에서 이 파일은 자식 14개의 부모라 자식 매치에서도
 * 다시 도는데, 여기에 리다이렉트를 걸면 무한 루프가 난다(`SPEC-FDH-117 §3` CodeGen 실측).
 * 탭 없는 진입의 리다이렉트는 `/anime/{animeId}`에서만 매치되는 index 라우트가 진다(LD-3).
 * `loader`는 그 함정과 무관하다 — 다시 돌아도 결과가 같아 순환이 생기지 않는다.
 */
export const Route = createFileRoute('/anime/$animeId')({
  loader: ({ context, params }) => {
    const animeId = parseAnimeId(params.animeId)
    // 형식이 틀린 식별자는 조회를 보내지 않고 셸의 공통 404로 보낸다(§5 10~13 · 케이스 14).
    if (animeId === null) throw notFound()

    // ⚠ await 하지 않는다 — 기다리면 제목 하나 때문에 탭바와 탭 14개가 함께 늦는다.
    // 프리페치만 걸고 제목 자리는 서스펜스가 채운다(§2 FR-4 1·2항).
    void context.queryClient.prefetchQuery(animeHeaderQueryOptions(animeId))
  },
  component: AnimeWorkspaceLayout,
})

/**
 * 경로 세그먼트를 작품 식별자로 읽는다. 양의 안전 정수가 아니면 `null`이다.
 *
 * 숫자만 받는 것은 `Number()` 혼자로는 `0x15`·`1e3`·` 21 `까지 통과시키기 때문이다 —
 * 그런 문자열이 조회로 새면 화면 주소와 조회 대상이 어긋난다.
 *
 * index 라우트도 이것을 쓴다 — 그쪽 `beforeLoad`가 이 `loader`보다 먼저 돌기 때문에,
 * 규칙이 두 벌이 되면 같은 주소가 진입 방식에 따라 다르게 판정된다.
 */
export function parseAnimeId(segment: string): number | null {
  if (!/^\d+$/.test(segment)) return null
  const animeId = Number(segment)
  return Number.isSafeInteger(animeId) && animeId > 0 ? animeId : null
}

function AnimeWorkspaceLayout() {
  return (
    <>
      <WorkspaceTabs />
      <Outlet />
    </>
  )
}
