import { useCallback, useState } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { useCowatchIdentity } from '@/hooks/use-cowatch-identity'
import { useHandoffRoom, type HandoffRoom } from '@/hooks/use-handoff-room'
import { useInstallFlow, type InstallView } from '@/hooks/use-install-flow'
import { useRoomJoin } from '@/hooks/use-room-join'
import { readCreateDraft } from '@/lib/cowatch-create-draft'
import { probeExtension, probeForRoom } from '@/lib/cowatch-extension'
import {
  parseHandoffTarget,
  type HandoffTarget,
} from '@/lib/cowatch-handoff-target'
import {
  ottFromSearchParam,
  roomOtt,
  type OttProvider,
} from '@/lib/cowatch-ott'
import type { HandoffSearch } from '@/routes/-cowatch-handoff-search'
import { CreatingRoomSummary } from './CreatingRoomSummary'
import { HandoffLayout } from './HandoffLayout'
import { ChatOnlyAction, InstallActions } from './InstallActions'
import { InstallFooter } from './InstallFooter'
import { installContent } from './install-content'
import { TargetRoomSlot } from './TargetRoomCard'

/**
 * `/cowatch/install` 본문 — 설치 필요·업데이트 필요·업데이트하는 중·새 버전을 받지 못함·새로고침 필요·
 * 설치 확인(W10·U1·U2·U3·R·W11)을 한 화면의 상태로 그린다.
 *
 * 주소 인자가 바뀌면 부른 쪽이 `key`로 새로 마운트해 상태를 처음부터 다시 시작한다. 만들던 입력값은 뜰
 * 때 한 번 읽기만 한다.
 */
export function InstallScreen({ search }: { search: HandoffSearch }) {
  const { t } = useTranslation()
  const [target] = useState(() => parseHandoffTarget(search))
  const searchOtt = ottFromSearchParam(search.ott)
  const flow = useInstallFlow(target, search.reason, searchOtt)
  const room = useHandoffRoom(target.kind === 'room' ? target.roomId : null)
  const identity = useCowatchIdentity()
  const [draft] = useState(() =>
    target.kind === 'creating' ? readCreateDraft() : null,
  )
  const join = useConfirmedJoin(target, room, flow.restart)
  // 방 OTT — 방 카드 스냅샷이 있으면 그 값, 없으면 주소의 `ott`(없으면 모름: 아는 OTT 이름을 모두 나열한 문구).
  const roomProvider =
    room.snapshot === null ? searchOtt : roomOtt(room.snapshot.provider)
  const content = installContent(
    flow.view,
    target.kind,
    flow.updateAcknowledged,
    t,
    roomProvider,
  )

  return (
    <HandoffLayout
      {...content}
      focusKey={flow.view}
      target={
        target.kind === 'room' ? (
          <TargetRoomSlot room={room} />
        ) : (
          draft !== null && <CreatingRoomSummary draft={draft} />
        )
      }
      actions={
        <InstallActions
          view={flow.view}
          targetKind={target.kind}
          hasDraft={draft !== null}
          isChecking={flow.isChecking}
          isJoinPending={join.isPending}
          onRecheck={flow.recheck}
          onUpdate={flow.startUpdate}
          onJoin={join.run}
        />
      }
      footer={
        <InstallFooter
          view={flow.view}
          targetKind={target.kind}
          notice={flow.notice}
          isMember={identity === 'member'}
          chatOnly={
            hasChatOnly(flow.view, target.kind, identity) ? (
              <ChatOnlyAction
                isPending={join.isPending}
                onChatOnly={join.runChatOnly}
              />
            ) : undefined
          }
        />
      }
    />
  )
}

/**
 * W11 「이 방으로 입장」 — 로비의 「참여하기」와 같은 입장(SD-5)이되 확장은 클릭 때 새로 확인한다. 새 확인은 방 카드
 * 스냅샷의 OTT로 판정한다 — 주소에 `ott` 없이 온 TVING 방도 규약 2 확장이면, 쿠팡플레이 방도 규약 3 확장이면
 * 「업데이트」로 다시 시작한다(LD-17). W10
 * 「채팅방만 이용하기」(`runChatOnly`)는 확장 확인 없이 같은 입장을 하고 채팅 화면으로 간다.
 *
 * 화면 상태가 바뀌어도 이 훅은 화면과 함께 남아 있어야 한다 — 새 확인이 막히면 설치 안내로 다시
 * 시작하는데, 그때 훅이 사라지면 입장 훅이 설치 안내 주소로 옮기지 못한다. 방 카드 스냅샷이 없으면(조회
 * 실패·신원 없음) 방 주소로 옮겨 방 모달에 나이 질문·판정·입장을 맡긴다(채팅으로만이면 그 표시를 싣는다).
 */
function useConfirmedJoin(
  target: HandoffTarget,
  room: HandoffRoom,
  restart: (result: 'missing' | 'outdated' | 'web-outdated') => void,
) {
  const navigate = useNavigate()
  const provider: OttProvider | null =
    room.snapshot === null ? null : roomOtt(room.snapshot.provider)
  const awaitProbe = useCallback(async () => {
    const result = probeForRoom(await probeExtension(), provider)
    if (result !== 'ready' && result !== 'unsupported') restart(result)
    return result
  }, [provider, restart])
  const { join, isPending } = useRoomJoin(awaitProbe)

  function run() {
    if (target.kind !== 'room') return
    if (room.state === 'ready' && room.snapshot !== null) {
      join(
        {
          roomId: target.roomId,
          visibility: room.snapshot.visibility,
          provider: room.snapshot.provider,
        },
        'external',
      )
      return
    }
    void navigate({
      to: '/cowatch/rooms/$roomId',
      params: { roomId: target.roomId },
      // 방 모달에서 나이 질문을 지나 참여해도 설치 안내에서 이어 간 참여로 센다(방문 분석).
      state: { cowatchJoinFrom: 'install' },
    })
  }

  function runChatOnly() {
    if (target.kind !== 'room') return
    if (room.state === 'ready' && room.snapshot !== null) {
      join(
        {
          roomId: target.roomId,
          visibility: room.snapshot.visibility,
          provider: room.snapshot.provider,
        },
        'external',
        { chatOnly: true },
      )
      return
    }
    void navigate({
      to: '/cowatch/rooms/$roomId',
      params: { roomId: target.roomId },
      search: { chatOnly: 1 },
      state: { cowatchJoinFrom: 'install' },
    })
  }

  return { run, runChatOnly, isPending }
}

/**
 * 「채팅방만 이용하기」를 두는가 — 방 대상의 설치 필요(W10), 그리고 회원이 아닌 사람의 업데이트 필요(U1, 비회원을
 * 모르는 예전 확장)다. 회원의 업데이트 필요와 세션 확정 전에는 두지 않는다.
 */
function hasChatOnly(
  view: InstallView,
  targetKind: HandoffTarget['kind'],
  identity: ReturnType<typeof useCowatchIdentity>,
): boolean {
  if (targetKind !== 'room') return false
  if (view === 'install') return true
  return view === 'update' && (identity === 'guest' || identity === null)
}
