import { createFileRoute, notFound, redirect } from '@tanstack/react-router'
import { parseAnimeId } from './anime.$animeId'

/**
 * 탭 없는 진입 `/anime/{animeId}`를 첫 탭으로 보낸다 (ARCH-FDH-134 LD-3).
 *
 * 리다이렉트가 **부모 레이아웃이 아니라 여기** 있는 것이 이 파일의 존재 이유다 — 부모는 자식
 * 매치에서도 도는 반면 index는 `/anime/{animeId}`에서만 매치돼 순환이 없다(§8 1~4).
 *
 * 컴포넌트를 렌더한 뒤 이동하면 빈 화면이 한 번 깜빡이므로 `beforeLoad`에서 던진다
 * (`routes/index.tsx` 선례).
 *
 * `replace`인 것은 되돌아올 자리를 남기지 않기 위해서다 — 남기면 개요에서 뒤로가기 했을 때
 * `/anime/{animeId}`가 곧바로 다시 개요로 밀어내 뒤로가기가 걸린다(FR-6).
 *
 * ⚠ 식별자 검증이 여기에도 있는 것은 **순서 때문**이다. 라우터는 매치 전체의 `beforeLoad`를
 * 먼저 돌리고 그다음에 `loader`를 돌리므로, 검증이 레이아웃 `loader`에만 있으면 `/anime/abc`가
 * 먼저 `/anime/abc/overviews`로 `replace` 된 뒤에야 404가 난다 — 사용자가 친 주소는 사라지고
 * 히스토리에도 남지 않는다. 규칙 자체는 레이아웃의 `parseAnimeId` 한 벌을 그대로 쓴다(§5 10~13).
 */
export const Route = createFileRoute('/anime/$animeId/')({
  beforeLoad: ({ params }) => {
    if (parseAnimeId(params.animeId) === null) throw notFound()

    throw redirect({
      to: '/anime/$animeId/overviews',
      params,
      replace: true,
    })
  },
})
