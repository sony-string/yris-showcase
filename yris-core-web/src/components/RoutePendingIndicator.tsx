import { useTranslation } from 'react-i18next'
import { Spinner } from '@astryxdesign/core/Spinner'

/**
 * 라우터 레벨 로딩 UI — `router.tsx`의 `defaultPendingComponent`가 렌더한다.
 * 컴포넌트별 스피너를 두는 대신 라우트 전환·로더 프리페치 대기를 여기서 한 번에 표시한다.
 *
 * 접근 가능 이름은 `common.loading` 번들 값이다 — 리터럴로 두면 표시 언어를 바꿔도 안 바뀐다
 * (SC-7).
 */
export function RoutePendingIndicator() {
  const { t } = useTranslation()

  return (
    // Spinner가 자체적으로 role="status"를 달기 때문에 래퍼에 또 달면 status가 둘이 된다.
    // 래퍼는 배치만 맡고 접근 가능 이름은 Spinner의 aria-label 하나로 둔다.
    <div className="flex w-full items-center justify-center py-16">
      <Spinner size="lg" aria-label={t('common.loading')} />
    </div>
  )
}
