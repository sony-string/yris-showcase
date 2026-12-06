import { useCallback, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { siteImageFeed } from '@/lib/kakao-share'
import { kakaoShareUrl, shareUrl } from '@/lib/share-link'
import { KurumiButton } from '../KurumiButton'
import type { NotifyKurumi } from '../use-kurumi-snackbar'
import { drawShareCard } from './draw-share-card'
import { canShareFiles, downloadBlob } from './save-image'
import type { CreateShareImage, ShareCard } from './share-card'
import { ShareDialog } from './ShareDialog'
import { ShareFallbackField } from './ShareFallbackField'
import { ShareOptions } from './ShareOptions'
import { isShareCancelled, useLinkShare } from './use-link-share'
import type { ShareAnalytics } from './use-link-share'
import { useShareImage } from './use-share-image'

interface ResultShareProps {
  /** 공유할 경로 — 쿼리까지 포함한다(`/event/kurumi/quiz?t=kurumi`). */
  path: string
  /** 「나도 해 보기」가 여는 게임 경로 — 카카오톡 메시지의 두 번째 버튼(`/event/kurumi/quiz`). */
  gamePath: string
  /** 공유 시트·X 글·카카오톡 메시지의 제목. */
  title: string
  /** 카카오톡 메시지 설명 — 결과를 한 줄로(최고 잔고·버틴 시간, 닮은 인물의 별명). */
  kakaoDescription: string
  /** 내려받을 PNG 이름 — `kurumi-trade-result.png`. */
  fileName: string
  /** 공유 이미지에 싣는 결과. */
  card: ShareCard
  /** 방문 분석 `event_share`에 싣는 게임·결과. */
  analytics: ShareAnalytics
  /** 이미지 만들기 — 기본은 canvas로 그리는 진짜 구현, 테스트는 가짜를 넘긴다. */
  createImage?: CreateShareImage
  onNotify: NotifyKurumi
}

/**
 * 두 게임 결과의 「결과 공유」 — 누르면 「결과 공유하기」 창을 열고 그때 공유 카드 PNG를 미리 만든다. 창에는 공유
 * 수단 한 줄(카카오톡·X·링크 복사·다른 앱, `ShareOptions`)과 「이미지 저장」이 있다.
 *
 * 카카오톡 메시지는 사이트 기본 그림에 결과 제목·한 줄 설명, 버튼 둘(결과 보기 · 나도 해 보기)이다.
 *
 * 「이미지 저장」: 휴대폰에서 파일을 실을 수 있으면 공유 시트에 PNG만 싣는다(거기서 사진 저장·인스타로 이어진다).
 * 안 되면(PC) PNG를 내려받는다. 누른 순간 바로 공유 시트를 불러야 하므로(특히 iOS) 여기서는 아무것도 기다리지
 * 않는다 — 이미지는 창이 열릴 때 이미 만들어 둔 것만 쓴다(`useShareImage`).
 */
export function ResultShare({
  path,
  gamePath,
  title,
  kakaoDescription,
  fileName,
  card,
  analytics,
  createImage = drawShareCard,
  onNotify,
}: ResultShareProps) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const [isOpen, setIsOpen] = useState(false)
  const link = useLinkShare(onNotify, analytics)
  const handleImageFail = useCallback(
    () => onNotify({ text: t('event.kurumi.resultShare.imageFailed') }),
    [onNotify, t],
  )
  const image = useShareImage(card, createImage, handleImageFail)
  const url = shareUrl(path)
  const kakaoFeed = siteImageFeed({
    title,
    description: kakaoDescription,
    url: kakaoShareUrl(path),
    buttons: [
      { title: t('event.kurumi.share.kakaoResult'), url: kakaoShareUrl(path) },
      { title: t('event.kurumi.share.kakaoTry'), url: kakaoShareUrl(gamePath) },
    ],
  })

  function handleOpenClick() {
    setIsOpen(true)
    image.prepare()
  }

  function download(blob: Blob) {
    downloadBlob(blob, fileName)
    link.record('image')
    onNotify({
      text: t('event.kurumi.resultShare.imageSaved'),
      tone: 'success',
    })
  }

  function handleSaveImageClick() {
    const blob = image.blob
    if (blob === null) {
      // 실패했던 이미지 — 다시 만든다(만드는 중이면 버튼이 꺼져 있어 여기 오지 않는다).
      image.prepare()
      return
    }
    setIsOpen(false)
    const file = new File([blob], fileName, { type: 'image/png' })
    const data: ShareData = { files: [file], title }
    if (!isPhone || !canShareFiles(data)) {
      download(blob)
      return
    }
    navigator.share(data).then(
      () => link.record('image'),
      (error: unknown) => {
        if (isShareCancelled(error)) return
        // 공유 시트를 열지 못했다 — 내려받기로 넘어간다.
        download(blob)
      },
    )
  }

  return (
    <div className="flex min-w-0 flex-col items-stretch gap-2">
      <KurumiButton
        label={t('event.kurumi.resultShare.button')}
        variant="accent"
        className="w-full"
        onClick={handleOpenClick}
      />
      {link.fallbackUrl !== null && (
        <ShareFallbackField url={link.fallbackUrl} className="w-full" />
      )}
      <ShareDialog
        isOpen={isOpen}
        title={t('event.kurumi.resultShare.title')}
        onClose={() => setIsOpen(false)}
      >
        <ShareOptions
          url={url}
          title={title}
          kakaoFeed={kakaoFeed}
          link={link}
          onPick={() => setIsOpen(false)}
        />
        <KurumiButton
          label={t('event.kurumi.resultShare.saveImage')}
          variant="primary"
          className="w-full"
          isLoading={image.status === 'pending' || image.status === 'idle'}
          onClick={handleSaveImageClick}
        />
      </ShareDialog>
    </div>
  )
}
