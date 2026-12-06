import { useEffect, useId, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'

interface ShareCopyFallbackProps {
  url: string
  /** 닫힘 — ×·Esc로 닫았으면 `true`(초점을 「공유하기」로 돌린다), 판 밖을 눌렀으면 `false`다. */
  onClose: (shouldReturnFocus: boolean) => void
}

/**
 * 링크 전체를 고르고 칸은 링크 앞(`https://yris.moe/…`)을 보이게 둔다 — 고르면 칸이 링크 끝으로 밀린다. iOS 사파리는
 * `select()`로는 고르지 않아 범위로 준다.
 */
function selectLink(input: HTMLInputElement) {
  input.setSelectionRange(0, input.value.length)
  input.scrollLeft = 0
}

/**
 * 복사가 막혔을 때(인앱 브라우저·클립보드 권한 거절) 「공유하기」 아래에 붙는 판 — 링크를 골라 둔 칸에서 직접
 * 복사하게 한다(SPEC-FDH-392-board-web §2 「티어표 화면」). 저절로 닫히지 않고 ×·Esc·판 밖 누르기로 닫힌다.
 *
 * ponytail: 판을 버튼 오른쪽 끝에 맞춘다. PC 머리가 줄바꿈될 만큼 좁은 창(약 620px 밑)에서는 왼쪽이 화면 밖으로
 * 나갈 수 있다 — 그런 창에서 복사가 막히는 일이 생기면 열 때 버튼 위치를 재서 맞출 쪽을 고른다.
 */
export function ShareCopyFallback({ url, onClose }: ShareCopyFallbackProps) {
  const { t } = useTranslation()
  const panelRef = useRef<HTMLDivElement>(null)
  const inputRef = useRef<HTMLInputElement>(null)
  const messageId = useId()

  useEffect(() => {
    const input = inputRef.current
    if (input === null) return
    input.focus()
    selectLink(input)
  }, [])

  useEffect(() => {
    function handlePointerDown(event: PointerEvent) {
      const isInside =
        event.target instanceof Node &&
        panelRef.current?.contains(event.target) === true
      if (!isInside) onClose(false)
    }
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') onClose(true)
    }
    window.addEventListener('pointerdown', handlePointerDown, true)
    window.addEventListener('keydown', handleKeyDown)
    return () => {
      window.removeEventListener('pointerdown', handlePointerDown, true)
      window.removeEventListener('keydown', handleKeyDown)
    }
  }, [onClose])

  return (
    <div
      ref={panelRef}
      className="bg-surface border-border shadow-chat-nudge absolute top-full right-0 z-30 mt-2 flex w-72 max-w-[calc(100vw-2rem)] flex-col gap-2 rounded-lg border p-3"
    >
      <div className="flex items-start gap-2">
        <p id={messageId} className="text-secondary min-w-0 flex-1 text-sm">
          <strong className="text-primary block font-bold">
            {t('tierList.share.failed')}
          </strong>
          {t('tierList.share.failedHint')}
        </p>
        <IconButton
          label={t('common.close')}
          variant="ghost"
          size="sm"
          icon={<Icon icon="close" size="sm" />}
          onClick={() => onClose(true)}
        />
      </div>
      <input
        ref={inputRef}
        type="text"
        readOnly
        value={url}
        aria-label={t('tierList.share.linkLabel')}
        aria-describedby={messageId}
        onFocus={(event) => selectLink(event.currentTarget)}
        className="border-border bg-body text-primary w-full rounded-md border px-2.5 py-2 text-sm"
      />
    </div>
  )
}
