import { useId } from 'react'
import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Dialog } from '@astryxdesign/core/Dialog'
import {
  BODY_FONT,
  FOCUS_RING,
  HEAVY_FONT,
  KURUMI_THEME,
} from '../kurumi-theme'

interface ShareDialogProps {
  isOpen: boolean
  /** 창 제목 — 「결과 공유하기」·「이벤트 공유하기」. */
  title: string
  /** 공유 수단 — 아이콘 줄(`ShareOptions`)과, 결과 공유면 그 아래 「이미지 저장」. */
  children: ReactNode
  onClose: () => void
}

/**
 * 공유 창 — 제목과 「어디로 보낼까요?」 아래에 공유 수단을 놓는다. 바깥을 누르거나 Escape·닫기 버튼으로 닫힌다.
 *
 * 모양은 신고·삭제 확인 창(`CommentConfirmDialog`)과 같다 — Astryx `Dialog`(포커스 가둠·Escape·포털)에 안쪽만
 * 이 페이지 모양으로 그리고, 포털이라 테마를 직접 단다.
 */
export function ShareDialog({
  isOpen,
  title,
  children,
  onClose,
}: ShareDialogProps) {
  const { t } = useTranslation()
  const titleId = useId()
  const descriptionId = useId()

  return (
    <Dialog
      isOpen={isOpen}
      onOpenChange={(open) => {
        if (!open) onClose()
      }}
      purpose="info"
      aria-labelledby={titleId}
      aria-describedby={descriptionId}
      width={342}
      padding={0}
      style={KURUMI_THEME}
      className="rounded-[20px] border-[2.5px] border-(--ku-ink) bg-(--ku-surface) text-(--ku-ink) shadow-(--ku-shadow-6) backdrop:bg-[#2b2230]/45 backdrop:[backdrop-filter:none]"
    >
      <div className={`flex flex-col gap-4 p-6 ${BODY_FONT}`}>
        <div className="flex items-start justify-between gap-3">
          <h2
            id={titleId}
            className={`m-0 text-xl leading-[1.3] break-keep ${HEAVY_FONT}`}
          >
            {title}
          </h2>
          <button
            type="button"
            aria-label={t('event.kurumi.share.close')}
            onClick={onClose}
            className={`-mt-1 -mr-2 flex size-9 shrink-0 items-center justify-center rounded-full text-(--ku-ink-soft) ${FOCUS_RING}`}
          >
            <svg viewBox="0 0 18 18" aria-hidden="true" className="size-4.5">
              <path
                d="M4.5 4.5l9 9m0-9l-9 9"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
              />
            </svg>
          </button>
        </div>
        <p
          id={descriptionId}
          className="m-0 text-sm leading-normal font-medium break-keep text-(--ku-ink-soft)"
        >
          {t('event.kurumi.share.body')}
        </p>
        {children}
      </div>
    </Dialog>
  )
}
