import type { ComponentProps, ReactNode } from 'react'
import { NoticeSnackbarBand } from '@/components/notice-snackbar/NoticeSnackbarBand'
import { RoomFrame, type RoomMenuItem } from '@/components/RoomFrame'
import { useRoomFrameProps } from '@/lib/handoff/ext-room'
import { useVisibleRoom } from '@/stores/open-rooms-store'
import { SyncBar } from '@/sync/bar/SyncBar'

const NO_MENU_ITEMS: RoomMenuItem[] = []

interface RoomScreenProps {
  /** 기본 머리줄 대신 그릴 머리줄 — `RoomFrame`의 `header` 그대로(채팅 `ChatHeader`). */
  header?: ComponentProps<typeof RoomFrame>['header']
  /** 본문 자리(채팅 `ChatPanel`). 없으면 비운다. */
  children?: ReactNode
}

/**
 * P01 방 화면 조립(ARCH §3). 골격 `RoomFrame`에 ext-room `useRoomFrameProps`(종료 띠·참여자 목록
 * 버튼)를 펼쳐 넣고 `syncBar` 자리에 싱크 바(FDH-233)를 둔다. 채팅(FDH-237)은 `PanelBody`가
 * `header`·`children`으로 넣는다. ⋮ 메뉴 항목 자리는 비워 둔다.
 *
 * 설문 공지 띠(core-web #237)는 `banner` 자리에 ext-room 띠 다음으로 둔다 — 「채팅」·「챗봇」 탭 줄 바로 아래(종료 띠가
 * 있으면 그 아래)이고, 흐름 안이라 두 탭 본문이 그만큼 아래로 밀린다. ext-room 띠는 `lib/room/`(웹 복사 대상)이
 * 만들어 거기에 더하지 않고 여기서 잇는다.
 */
export function RoomScreen({ header, children = null }: RoomScreenProps) {
  const room = useVisibleRoom()
  const { banner, ...frameProps } = useRoomFrameProps(room?.roomId ?? '')

  return (
    <section aria-label="P01" className="flex min-h-0 flex-1 flex-col">
      <RoomFrame
        menuItems={NO_MENU_ITEMS}
        syncBar={<SyncBar />}
        {...frameProps}
        banner={
          <>
            {banner}
            <NoticeSnackbarBand />
          </>
        }
        header={header}
      >
        {children}
      </RoomFrame>
    </section>
  )
}
