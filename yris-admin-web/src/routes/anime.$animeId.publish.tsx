import { createFileRoute } from '@tanstack/react-router'
import { z } from 'zod'
import { PublishTab } from './-anime-publish/PublishTab'
import type { PublishLang } from '@/schemas/publish'

/**
 * `작품 게시` 탭 (SPEC-FDH-146-publish-web §3.1).
 *
 * 경계·언어는 컴포넌트 state가 아니라 **검색 파라미터**에 산다(`conventions.md` §7) — 주소를
 * 건네면 같은 경계가 열리고 새로고침이 공짜로 된다.
 *
 * **`catch`를 쓰는 이유는 주소를 손으로 고친 값이 화면을 깨지 않게 하기 위해서다** — 어휘 밖
 * 값은 미지정으로 접히고, 미지정은 요청에서 그 파라미터를 **빼는 것**이다. 화면이 `ko`·`max`를
 * 대신 채워 보내지 않는다(§3.1 2~3항).
 *
 * 작품 식별자 검증은 부모 레이아웃이 이미 진다 — 여기서 다시 하지 않는다(§2 라우트 8항).
 */
const publishSearchSchema = z.object({
  boundary: z.coerce.number().int().positive().optional().catch(undefined),
  lang: z.enum(['ko', 'en']).optional().catch(undefined),
})

export const Route = createFileRoute('/anime/$animeId/publish')({
  validateSearch: (search: Record<string, unknown>) =>
    publishSearchSchema.parse(search),
  component: AnimePublishPage,
})

function AnimePublishPage() {
  const { animeId } = Route.useParams()
  const { boundary, lang } = Route.useSearch()
  const navigate = Route.useNavigate()

  /**
   * 바뀐 축만 주소에 넣고 이동한다.
   *
   * `replace`를 쓰지 않는다 — 뒤로 가기로 이전 경계에 돌아갈 수 있어야 한다(§3.1 4항).
   */
  function handleSearchChange(next: { boundary?: number; lang?: PublishLang }) {
    void navigate({ search: (current) => ({ ...current, ...next }) })
  }

  return (
    <PublishTab
      // 경로 세그먼트는 문자열이다 — 조회 함수에 넘기기 전에 숫자로 좁힌다(§3.1 5항).
      animeId={Number(animeId)}
      boundary={boundary}
      lang={lang}
      onSearchChange={handleSearchChange}
    />
  )
}
