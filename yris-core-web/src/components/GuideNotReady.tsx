import { useTranslation } from 'react-i18next'

/**
 * "준비 중" 화면 (FR-9 · SD-4) — `blocks: []`일 때 본문 자리에만 나온다.
 * 헤더·페이저는 정상 유지된다(다른 회차로 이동 가능) — 자동 폴백은 없다(상향 폴백 금지 C-1).
 */
export function GuideNotReady() {
  const { t } = useTranslation()
  return (
    <section
      role="status"
      className="flex flex-col items-center gap-2 py-16 text-center"
    >
      <p className="text-primary font-heading text-xl">
        {t('guide.notReady.title')}
      </p>
      <p className="text-secondary">{t('guide.notReady.description')}</p>
    </section>
  )
}
