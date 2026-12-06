import { createFileRoute, useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { eventKurumiMarketQueryOptions } from '@/api/event-kurumi'
import { KurumiSourceNote } from './-event-kurumi/KurumiFrame'
import { KurumiQuiz } from './-event-kurumi/KurumiQuiz'
import { quizSearchSchema } from './-event-kurumi/kurumi-search'
import { useKurumiHead } from './-event-kurumi/use-kurumi-head'
import { useKurumiNotify } from './-event-kurumi/use-kurumi-snackbar'

/**
 * 게임 2 「내 투자 성향, 누구랑 닮았을까?」(`/event/kurumi/quiz`) — 「오늘의 시장」 → 5문항 → 닮은 인물. 진행은
 * 주소에 싣지 않는다(새로 고치면 첫 화면부터). 화면에 TMDB 그림(인물 표정)이 있어 맨 아래 출처 줄을 둔다.
 *
 * 친구가 공유한 결과는 `?t=<인물>`로 온다. 허용값이 아니면 조용히 무시하고 첫 화면을 그린다. 「나도 해 보기」는
 * 그 쿼리를 걷는다(주소 교체 — 뒤로 가기가 친구 결과로 돌아가지 않게).
 *
 * 시장 지수는 미리 부르기만 하고 기다리지 않는다 — 실패해도 화면은 숫자 없이 그대로 뜬다.
 */
export const Route = createFileRoute('/event/kurumi/quiz')({
  validateSearch: quizSearchSchema,
  loader: ({ context }) => {
    void context.queryClient.prefetchQuery(eventKurumiMarketQueryOptions())
  },
  component: KurumiQuizPage,
})

function KurumiQuizPage() {
  const { t } = useTranslation()
  const navigate = useNavigate({ from: Route.fullPath })
  const { t: friendCharacter } = Route.useSearch()
  const notify = useKurumiNotify()
  useKurumiHead(t('event.kurumi.quiz.title'))

  function handleFriendResultClear() {
    void navigate({
      search: (previous) => ({ ...previous, t: undefined }),
      replace: true,
    })
  }

  return (
    <div className="flex flex-1 flex-col">
      <KurumiQuiz
        friendCharacter={friendCharacter}
        onTryMine={handleFriendResultClear}
        onNotify={notify}
      />
      <KurumiSourceNote />
    </div>
  )
}
