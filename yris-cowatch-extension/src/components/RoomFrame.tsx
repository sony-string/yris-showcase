import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { DropdownMenu } from '@astryxdesign/core/DropdownMenu'
import { useVisibleRoom } from '@/stores/open-rooms-store'

export interface RoomMenuItem {
  id: string
  label: string
  onSelect(): void
}

interface RoomFrameProps {
  menuItems: RoomMenuItem[]
  /** 머리줄 바로 아래 띠(ext-room 종료 띠 P30 등). */
  banner?: ReactNode
  /** 싱크 바 자리(FDH-233). */
  syncBar?: ReactNode
  /** 있으면 인원 수 칸이 버튼이 된다(ext-room 참여자 목록). */
  onViewerCountClick?: () => void
  /**
   * 있으면 기본 머리줄 대신 그린다(같이보기 채팅 Figma `FDH240/Header`). 보이는 방 제목과 인원 수 누름을
   * 그대로 넘긴다 — 바꾼 머리줄도 방 제목을 보이고 참여자 목록을 연다(FDH-234 SD-15 · PRD-FDH-234 US-12-1).
   */
  header?: (frame: {
    title: string
    onViewerCountClick?: () => void
  }) => ReactNode
  children: ReactNode
}

/**
 * P01 방 화면 틀(SPEC-FDH-234-ext-shell §2 「방 화면 틀」 · ARCH §5.3). 머리줄(보이는 방 제목·
 * 인원 수·⋮)과 `banner`·`syncBar`·`children` 자리만 그린다. 제목·인원 수는 연 방 목록의
 * 보이는 방(맨 앞 줄)에서 읽는다 — 인원 수 첫 값은 입장 스냅샷, 그 뒤는 ext-connection이 고친다.
 */
export function RoomFrame({
  menuItems,
  banner,
  syncBar,
  onViewerCountClick,
  header,
  children,
}: RoomFrameProps) {
  const { t } = useTranslation()
  const room = useVisibleRoom()

  const title = room?.snapshot?.title ?? ''
  const viewerCount = room?.viewerCount ?? null
  const viewerCountText =
    viewerCount === null
      ? null
      : t('panel.room.viewerCount', { count: viewerCount })

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      {header ? (
        header({ title, onViewerCountClick })
      ) : (
        <header className="border-border flex items-center gap-2 border-b px-4 py-3">
          <h1 className="text-primary min-w-0 flex-1 truncate text-base font-bold">
            {title}
          </h1>
          {viewerCountText !== null &&
            (onViewerCountClick ? (
              <button
                type="button"
                aria-label={t('panel.room.members')}
                onClick={onViewerCountClick}
                className="text-secondary hover:bg-overlay-hover shrink-0 rounded-lg px-2 py-1 text-sm"
              >
                {viewerCountText}
              </button>
            ) : (
              <span className="text-secondary shrink-0 text-sm">
                {viewerCountText}
              </span>
            ))}
          {menuItems.length > 0 && (
            <DropdownMenu
              button={{
                label: t('panel.room.menu'),
                icon: '⋮',
                isIconOnly: true,
                variant: 'ghost',
              }}
              items={menuItems.map((item) => ({
                label: item.label,
                onClick: item.onSelect,
              }))}
            />
          )}
        </header>
      )}
      {banner}
      {syncBar}
      <div className="min-h-0 flex-1">{children}</div>
    </div>
  )
}
