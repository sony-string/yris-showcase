import { useTranslation } from 'react-i18next'

/** 각주가 놓이는 바탕 — 어두운 화면 면(`screen`) · 셸 면(`default`). */
type CowatchFootnoteSurface = 'screen' | 'default'

// 통째로 적는다(Tailwind). 두 색 모두 자기 바탕 위에서 4.5:1을 넘는다.
const TEXT: Record<CowatchFootnoteSurface, string> = {
  screen: 'text-on-landing-screen-muted',
  default: 'text-secondary',
}

interface CowatchFootnoteProps {
  surface: CowatchFootnoteSurface
  /** 배치 클래스. */
  className?: string
}

/**
 * 같이보기 문구의 「OTT*」 각주 — 「* 넷플릭스·TVING·쿠팡플레이를 지원해요.」 한 줄.
 *
 * 같이보기를 말하는 덩어리(표지 같이보기 문 · 같이보기 챕터 첫 섹션 · 마무리 같이보기 갈래)마다 「OTT」가
 * 처음 나오는 곳에 `*`를 달고, 그 덩어리 아래에 이 줄을 둔다. 글자는 13px(`text-landing-ui`) 아래로 내리지 않는다.
 */
export function CowatchFootnote({
  surface,
  className = '',
}: CowatchFootnoteProps) {
  const { t } = useTranslation()

  return (
    <p
      className={`text-landing-ui break-keep lg:text-base ${TEXT[surface]} ${className}`}
    >
      {t('landing.common.ottFootnote')}
    </p>
  )
}
