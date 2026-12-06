import { useCallback, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useTranslation } from 'react-i18next'
import { ShareIcon } from '@/components/ShareIcon'
import { Snackbar, type SnackbarMessage } from '@/components/Snackbar'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { shareUrl } from '@/lib/share-link'

interface GuideShareButtonProps {
  /** 공유할 앱 경로 — 지금 보는 회차의 정규형 주소다. */
  path: string
  /** 공유 시트 제목 — 회차 제목을 넣지 않는다(스포일러). */
  title: string
  className: string
}

/**
 * 가이드 히어로의 「공유하기」 — 휴대폰 배치에서는 기기 공유 시트를 열고, 그 밖(PC·공유 시트가 없는
 * 브라우저)에서는 링크를 복사해 아래 알림으로 알린다.
 *
 * 공유 시트를 사용자가 닫으면(`AbortError`) 아무것도 하지 않는다. 다른 이유로 실패하면 복사로 넘어간다.
 * 복사가 거부되면 주소창에서 직접 복사하라고 알린다 — 지금 보는 주소가 곧 공유할 회차다.
 *
 * 알림은 `body`에 띄운다. 이 버튼은 히어로 안에서 층(z)을 올린 묶음 속이라, 그 안에 두면 알림이 그 층에
 * 갇혀 화면 아래의 챗봇 입력바 밑으로 들어간다.
 */
export function GuideShareButton({
  path,
  title,
  className,
}: GuideShareButtonProps) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const [snackbar, setSnackbar] = useState<SnackbarMessage | null>(null)
  // 알림마다 새 번호 — 연달아 눌러도 새 알림으로 시간이 처음부터 간다.
  const snackbarSerialRef = useRef(0)

  const handleSnackbarDismiss = useCallback(() => setSnackbar(null), [])

  function notify(message: Omit<SnackbarMessage, 'id'>) {
    snackbarSerialRef.current += 1
    setSnackbar({ id: snackbarSerialRef.current, ...message })
  }

  async function copyLink(url: string) {
    try {
      await navigator.clipboard.writeText(url)
      notify({ text: t('guide.share.copied'), tone: 'success' })
    } catch {
      notify({ text: t('guide.share.copyFailed') })
    }
  }

  async function handleShareClick() {
    const url = shareUrl(path)
    if (isPhone && typeof navigator.share === 'function') {
      try {
        await navigator.share({ title, url })
        return
      } catch (error) {
        if (error instanceof DOMException && error.name === 'AbortError') {
          return
        }
      }
    }
    await copyLink(url)
  }

  return (
    <>
      <button
        type="button"
        onClick={() => void handleShareClick()}
        className={className}
      >
        <ShareIcon aria-hidden className="size-4" />
        {t('guide.share.open')}
      </button>
      {createPortal(
        <Snackbar message={snackbar} onDismiss={handleSnackbarDismiss} />,
        document.body,
      )}
    </>
  )
}
