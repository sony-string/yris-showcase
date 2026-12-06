import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { siteImageFeed } from '@/lib/kakao-share'
import { kakaoShareUrl, shareUrl } from '@/lib/share-link'
import { KurumiButton } from './KurumiButton'
import { ShareDialog } from './share/ShareDialog'
import { ShareFallbackField } from './share/ShareFallbackField'
import { ShareOptions } from './share/ShareOptions'
import { useLinkShare } from './share/use-link-share'
import type { NotifyKurumi } from './use-kurumi-snackbar'

/** 표지 공유가 보내는 주소 — 이벤트 첫 화면. */
const COVER_PATH = '/event/kurumi'

/** 표지 공유의 방문 분석 값 — 결과 전이라 결과가 없다. */
const COVER_ANALYTICS = { eventId: 'kurumi' } as const

interface CoverShareProps {
  /** 이벤트 이름 — 공유 시트·X 글·카카오톡 메시지의 제목. */
  title: string
  /** 한 줄 소개 — 카카오톡 메시지의 설명. */
  description: string
  onNotify: NotifyKurumi
}

/**
 * 표지의 「공유하기」 — 누르면 「이벤트 공유하기」 창에 공유 수단 한 줄(카카오톡·X·링크 복사·다른 앱)을 연다. 결과
 * 공유(`ResultShare`)와 같은 창이고 「이미지 저장」만 없다. 복사가 거부되면 버튼 아래에 주소 칸을 펼친다.
 */
export function CoverShare({ title, description, onNotify }: CoverShareProps) {
  const { t } = useTranslation()
  const [isOpen, setIsOpen] = useState(false)
  const link = useLinkShare(onNotify, COVER_ANALYTICS)
  const kakaoFeed = siteImageFeed({
    title,
    description,
    url: kakaoShareUrl(COVER_PATH),
    buttons: [
      {
        title: t('event.kurumi.share.kakaoOpen'),
        url: kakaoShareUrl(COVER_PATH),
      },
    ],
  })

  return (
    <div className="flex flex-col items-start gap-2">
      <KurumiButton
        label={t('event.kurumi.share.button')}
        variant="primary"
        onClick={() => setIsOpen(true)}
      />
      {link.fallbackUrl !== null && (
        <ShareFallbackField url={link.fallbackUrl} className="w-50" />
      )}
      <ShareDialog
        isOpen={isOpen}
        title={t('event.kurumi.share.title')}
        onClose={() => setIsOpen(false)}
      >
        <ShareOptions
          url={shareUrl(COVER_PATH)}
          title={title}
          kakaoFeed={kakaoFeed}
          link={link}
          onPick={() => setIsOpen(false)}
        />
      </ShareDialog>
    </div>
  )
}
