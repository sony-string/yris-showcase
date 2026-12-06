import { useTranslation } from 'react-i18next'
import { ProgressBar } from '@astryxdesign/core/ProgressBar'

interface QuotaGaugeProps {
  remaining: number
  limit: number
}

/**
 * 「오늘 남은 대화 n / 5」 게이지 (Figma `FDH112/QuotaGauge` · SD-5) — 입력창 바로 위.
 *
 * 값은 한도 조회와 스냅샷의 `quota`가 채운다(SPEC-FDH-112-web §2.3 2). 문장이 곧 막대의 접근성
 * 이름이다.
 */
export function QuotaGauge({ remaining, limit }: QuotaGaugeProps) {
  const { t } = useTranslation()
  return (
    <ProgressBar
      label={t('recall.quota', { n: remaining })}
      value={remaining}
      max={limit}
    />
  )
}
