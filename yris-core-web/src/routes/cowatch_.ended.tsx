import { createFileRoute, redirect } from '@tanstack/react-router'
import { EndedScreen } from '@/components/cowatch/handoff/EndedScreen'
import { handoffSearchKey } from '@/lib/cowatch-handoff-target'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { handoffSearchSchema } from './-cowatch-handoff-search'
import { useDocumentHead } from '@/hooks/use-document-head'
import { useTranslation } from 'react-i18next'

/** `/cowatch/ended` — 들어가려던 방이 이미 끝났을 때의 안내와 같은 작품 공개방 추천(W12). */
export const Route = createFileRoute('/cowatch_/ended')({
  validateSearch: handoffSearchSchema,
  beforeLoad: () => {
    if (!isCowatchEnabled()) throw redirect({ to: '/cowatch', replace: true })
  },
  component: CowatchEndedRoute,
})

function CowatchEndedRoute() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.cowatchEnded.title'), isIndexable: false })
  const search = Route.useSearch()

  return <EndedScreen key={handoffSearchKey(search)} search={search} />
}
