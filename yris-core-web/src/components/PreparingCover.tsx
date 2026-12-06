import { useTranslation } from 'react-i18next'
import { AnimeCover } from '@/components/AnimeCover'

interface PreparingCoverProps {
  /** 서버가 조립한 절대 URL. 커버가 아직 없는 작품이면 null이다. */
  url: string | null
  animeTitle: string
  /** 슬롯 상자의 크기·모양 — 쓰는 카드가 정한다. */
  className: string
  /** 화면 가까이 올 때 그림을 받는다 — `AnimeCover`의 같은 이름 값을 그대로 넘긴다. */
  isLazy?: boolean
}

/**
 * 볼 수 있는 가이드가 아직 없는 작품의 커버 — 색은 살린 채 어두운 층으로 눌러 그림은 알아볼 수 있게
 * 두고, 오른쪽 위에 「준비 중」 배지를 단다. 커버 없는 자리표시도 같은 층 아래에 깔린다.
 * 작품 목록 카드와 메인 큐레이션 카드가 같은 모양을 쓴다.
 *
 * 덮개와 배지 색은 테마와 무관한 고정값이다 — 다크에서도 같은 인상으로 「아직」을 알린다.
 */
export function PreparingCover({
  url,
  animeTitle,
  className,
  isLazy = false,
}: PreparingCoverProps) {
  const { t } = useTranslation()

  return (
    <div className={`relative ${className}`}>
      <AnimeCover
        url={url}
        animeTitle={animeTitle}
        className="size-full"
        isLazy={isLazy}
      />
      <div aria-hidden className="bg-cover-veil/60 absolute inset-0" />
      <span className="bg-cover-under-text text-on-cover-under-text absolute top-2 right-2 rounded-full px-2 py-1 text-[11px] leading-none font-bold">
        {t('anime.card.preparingBadge')}
      </span>
    </div>
  )
}
