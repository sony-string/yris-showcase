import { useId, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Dialog } from '@astryxdesign/core/Dialog'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'

const DIALOG_CLASS =
  'overscroll-none rounded-lg shadow-[0_8px_32px_rgba(0,0,0,0.16)]'

interface CowatchDialogProps {
  /** 모달 이름이 되는 제목의 ID. */
  labelledBy: string
  /** 모달 폭(px). 좁은 화면은 Dialog가 90vw로 줄인다. */
  width: number
  onClose: () => void
  children: ReactNode
}

/**
 * 방 만들기·편성표 모달의 바깥 틀 — 여백 28/28/24/28, 칸 사이 20, 본문 스크롤. 머리는 쓰는 쪽이 그린다
 * (편성표는 빨간 부제와 아이콘 버튼이 붙은 머리를 직접 그린다).
 *
 * 입력이 있는 모달이라 `purpose="form"`이다(배경 클릭으로 닫히지 않는다 — 치던 비밀번호·입력값을
 * 잃는다). Esc는 닫는다. 크기·스크롤 처리는 로그인 창과 같은 이유로 같게 둔다.
 */
export function CowatchDialog({
  labelledBy,
  width,
  onClose,
  children,
}: CowatchDialogProps) {
  return (
    <Dialog
      isOpen
      aria-labelledby={labelledBy}
      purpose="form"
      padding={0}
      width={width}
      maxHeight="calc(100dvh - 3rem)"
      className={DIALOG_CLASS}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div className="flex flex-col gap-5 overflow-y-auto overscroll-none px-7 pt-7 pb-6">
        {children}
      </div>
    </Dialog>
  )
}

interface CowatchModalFrameProps {
  title: string
  onClose: () => void
  children: ReactNode
}

/** 방 만들기·완료 화면의 틀 — 폭 560, 제목과 닫기(X), 본문. */
export function CowatchModalFrame({
  title,
  onClose,
  children,
}: CowatchModalFrameProps) {
  const { t } = useTranslation()
  const titleId = useId()

  return (
    <CowatchDialog labelledBy={titleId} width={560} onClose={onClose}>
      <header className="flex items-start justify-between gap-3">
        <h2
          id={titleId}
          className="font-heading text-primary text-2xl font-bold wrap-anywhere"
        >
          {title}
        </h2>
        <IconButton
          label={t('common.close')}
          variant="ghost"
          size="sm"
          icon={<Icon icon="close" size="md" />}
          onClick={onClose}
        />
      </header>
      {children}
    </CowatchDialog>
  )
}

interface RoomModalFrameProps {
  /** 모달 이름이 되는 요소의 ID — 화면마다 제목(방 제목·상태 제목)이 다르다. */
  labelledBy: string
  /** 설명 요소의 ID — 가운데 정렬 상태 화면의 설명. */
  describedBy?: string
  /** 칸 사이 간격 — 공개방 12, 비번방 14, 상태 화면 기본. */
  gapClass?: string
  onClose: () => void
  children: ReactNode
}

/**
 * 방 모달의 틀 — 폭 420, 사방 여백 28, 제목 줄과 닫기(X) 버튼이 없다. 닫기는 Esc와 화면의 텍스트
 * 버튼(「목록으로」·「취소」·「같이보기 목록으로」)이다.
 */
export function RoomModalFrame({
  labelledBy,
  describedBy,
  gapClass = 'gap-4',
  onClose,
  children,
}: RoomModalFrameProps) {
  return (
    <Dialog
      isOpen
      aria-labelledby={labelledBy}
      aria-describedby={describedBy}
      purpose="form"
      padding={0}
      width={420}
      maxHeight="calc(100dvh - 3rem)"
      className={DIALOG_CLASS}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div
        className={`flex flex-col overflow-y-auto overscroll-none p-7 ${gapClass}`}
      >
        {children}
      </div>
    </Dialog>
  )
}
