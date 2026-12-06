import type { TFunction } from 'i18next'

/**
 * 한도 소진 알림의 {t} — 충전 시각까지 남은 시간을 **분 단위로 올려** PRD §6 「시간 단위({t})」로
 * 적는다(SPEC-FDH-112-web §2.3 4). 60분 미만은 분만, 분이 0이면 시간만.
 *
 * 예: 59분 30초 → 60분 → 「1시간」 · 8시간 59분 30초 → 「9시간」 · 20초 → 「1분」(케이스 83).
 * 이미 지났으면 1분으로 적는다 — 그 순간 한도 재조회가 돌고 있다(§2.3 5).
 */
export function formatRechargeIn(
  resetsAt: string,
  now: number,
  t: TFunction,
): string {
  const minutes = Math.max(1, Math.ceil((Date.parse(resetsAt) - now) / 60_000))
  if (minutes < 60) return t('recall.duration.minutes', { m: minutes })
  const hours = Math.floor(minutes / 60)
  const rest = minutes % 60
  return rest === 0
    ? t('recall.duration.hours', { h: hours })
    : t('recall.duration.hoursMinutes', { h: hours, m: rest })
}
