import { createContext, useContext, useMemo } from 'react'
import { track } from '@/lib/analytics'
import { useExtensionProbe } from '@/hooks/use-extension-probe'
import { useOpenCreateModal } from '@/hooks/use-open-create-modal'
import { useRoomJoin } from '@/hooks/use-room-join'
import { seedCreateDraft } from '@/lib/cowatch-create-draft'
import type { AnimeTitle, RoomSummary } from '@/schemas/cowatch'

/**
 * 같이보기 방 참여·방 만들기 동작 — 로비 카드 「참여하기」·「방 만들기」·「첫 방 만들기」와 메인 블록의
 * 「참여하기」·좁은 폭 카드가 모두 이 한 곳을 부른다.
 *
 * 화면이 방 카드를 그리는 동안 확장을 미리 확인해 두고(참여 클릭 때 기다리지 않게), 참여는 그 결과로
 * 판정한다. 공개방은 확인 모달 없이 입장을 요청하고 결과를 방 주소 모달에서 보이며, 비번방은 방 주소로
 * 이동해 모달을 연다. 부른 자리가 로비면 방 모달로 옮길 때 로비 조건과 로비에서 열었다는 표시를 싣고,
 * 메인이면 실을 로비 조건이 없어 로비 밖 화면으로 부른다. 빈 로비 작품 칸의 방 만들기는 그 작품을
 * 골라 둔 채 연다.
 */
export type LobbyAction =
  | { kind: 'join'; room: RoomSummary }
  | {
      kind: 'create'
      /** 골라 둘 작품 — 없으면 보관된 입력값 그대로 연다. */
      anime?: { cowatchTitleId: number; title: AnimeTitle }
    }

/** 동작을 부른 자리. */
export type LobbyActionOrigin = 'lobby' | 'main'

export interface LobbyActions {
  run: (action: LobbyAction) => void
  /** 참여 흐름이 진행 중이다 — 끝날 때까지 「참여하기」를 막는다. */
  isJoinPending: boolean
}

/**
 * @param origin 부른 자리
 * @param isActive 확장 확인을 시작할 때인가 — 세션 확정 전이거나 그릴 방 카드가 없으면 거짓
 */
export function useCowatchActions(
  origin: LobbyActionOrigin,
  isActive: boolean,
): LobbyActions {
  const probe = useExtensionProbe(isActive)
  const { join, isPending } = useRoomJoin(probe.awaitResult)
  const openCreate = useOpenCreateModal()

  return useMemo(
    () => ({
      run: (action: LobbyAction) => {
        if (action.kind === 'join') {
          // 방 OTT를 함께 넘긴다 — TVING 방은 확장 규약 3 미만, 쿠팡플레이 방은 4 미만을 「업데이트」로 보낸다(LD-17).
          const { roomId, visibility, provider } = action.room
          join(
            { roomId, visibility, provider },
            origin === 'lobby' ? 'lobby' : 'external',
          )
        } else {
          // 회원이 아니어도 만들기 모달이 열린다(로그인은 모달 안 「방 만들기」에서 묻는다).
          track('cowatch_create_open', {
            open_from: origin === 'lobby' ? 'lobby' : 'home',
          })
          if (action.anime !== undefined) {
            seedCreateDraft(action.anime.cowatchTitleId, action.anime.title)
          }
          openCreate()
        }
      },
      isJoinPending: isPending,
    }),
    [join, openCreate, isPending, origin],
  )
}

const NO_ACTIONS: LobbyActions = { run: () => {}, isJoinPending: false }

/** 로비·메인 블록이 자기 동작을 아래 카드·버튼에 내려 주는 자리. */
export const LobbyActionsContext = createContext<LobbyActions>(NO_ACTIONS)

export function useLobbyActions(): LobbyActions {
  return useContext(LobbyActionsContext)
}
