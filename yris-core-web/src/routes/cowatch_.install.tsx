import { createFileRoute, redirect } from '@tanstack/react-router'
import { InstallScreen } from '@/components/cowatch/handoff/InstallScreen'
import { handoffSearchKey } from '@/lib/cowatch-handoff-target'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { handoffSearchSchema } from './-cowatch-handoff-search'
import { useDocumentHead } from '@/hooks/use-document-head'
import { useTranslation } from 'react-i18next'

/**
 * `/cowatch/install` — 확장 설치·업데이트·새로고침 안내와 설치 확인(W10·U1~U3·R·W11).
 *
 * 대상(`room`·`create`)과 첫 화면 힌트(`reason`)는 주소에만 있다 — 새로고침·새 탭에도 같은 대상으로
 * 돌아온다.
 */
export const Route = createFileRoute('/cowatch_/install')({
  validateSearch: handoffSearchSchema,
  beforeLoad: () => {
    if (!isCowatchEnabled()) throw redirect({ to: '/cowatch', replace: true })
  },
  component: CowatchInstallRoute,
})

function CowatchInstallRoute() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.cowatchInstall.title'), isIndexable: false })
  const search = Route.useSearch()

  return <InstallScreen key={handoffSearchKey(search)} search={search} />
}
