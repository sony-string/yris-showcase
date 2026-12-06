import { useTranslation } from 'react-i18next'
import { INPUT } from '../kurumi-theme'

/**
 * 복사가 거부됐을 때 버튼 아래에 펼치는 읽기 전용 주소 칸(시안 A/Input 모양) — 눌러서 통째로 골라 직접 복사한다.
 * 폭은 쓰는 쪽 자리에 맞춘다(`className`).
 */
export function ShareFallbackField({
  url,
  className = '',
}: {
  url: string
  className?: string
}) {
  const { t } = useTranslation()

  return (
    <input
      type="text"
      readOnly
      aria-label={t('event.kurumi.share.address')}
      value={url}
      onFocus={(event) => event.currentTarget.select()}
      className={`${INPUT} h-11 max-w-full font-bold ${className}`}
    />
  )
}
