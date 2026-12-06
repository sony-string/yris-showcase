import { useTranslation } from 'react-i18next'

/**
 * 가이드 태그 — 이은 우리 가이드 작품이 있으면 「가이드 있음」, 없으면 「가이드 없음」.
 *
 * @param text 글씨 — 없으면 로비 문구. 방 만들기 작품 목록은 자기 문구를 준다.
 */
export function CowatchGuideTag({
  hasGuide,
  text,
}: {
  hasGuide: boolean
  text?: string
}) {
  const { t } = useTranslation()

  return hasGuide ? (
    <span className="border-border bg-surface text-primary shrink-0 rounded-full border px-2 py-0.5 text-sm font-medium">
      {text ?? t('cowatch.room.guide')}
    </span>
  ) : (
    <span className="bg-body text-secondary shrink-0 rounded-full px-2 py-0.5 text-sm font-medium">
      {text ?? t('cowatch.room.noGuide')}
    </span>
  )
}
