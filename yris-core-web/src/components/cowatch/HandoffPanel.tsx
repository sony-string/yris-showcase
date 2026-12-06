import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { sendOpenRoom, type HandoffOutcome } from '@/lib/cowatch-extension'
import { ottContext, roomOtt } from '@/lib/cowatch-ott'
import type { RoomSnapshot } from '@/schemas/cowatch'
import { PublicRoomView } from './PublicRoomView'
import { OttPassLine } from './OttPassLine'
import { SECONDARY_SURFACE } from './modal-styles'

const BUTTON = 'h-11 rounded-md px-4 text-base font-bold'

interface HandoffPanelProps {
  room: RoomSnapshot
  ottUrl: string | null
  /** 입장 직후의 넘김 결과 — 보냈으면 인계 완료, 활성화가 식었으면 「<방 OTT>에서 열기」. */
  initial: HandoffOutcome
  onClose: () => void
}

/**
 * 확장에 방을 넘긴 뒤의 모달 — 공개방 모달과 같은 틀에 인계 완료와 활성화 만료 두 상태.
 *
 * 웹은 인계가 실제로 됐는지 모른다. 그래서 「패널 다시 열기」가 유일한 재시도 자리이고 같은 방·주소를
 * 다시 보낸다(확장이 같은 방의 재전송을 멱등으로 처리한다). 활성화가 식어 보내지 못했으면 안내 없이
 * 「<방 OTT>에서 열기」 하나를 두고, 누른 그 클릭으로 보낸다. 상태가 바뀔 때마다 포커스를 새 주 버튼으로
 * 옮긴다.
 *
 * 문구는 방 OTT 문장이다(SD-3). TVING·쿠팡플레이 방이면 인계 완료 안내 아래, 활성화 만료면 안내 자리에 이용권 줄을 둔다(SD-4)
 * — 로비·메인 카드로 바로 들어온 사람은 여기서 이용권 줄을 본다.
 */
export function HandoffPanel({
  room,
  ottUrl,
  initial,
  onClose,
}: HandoffPanelProps) {
  const { t } = useTranslation()
  const [outcome, setOutcome] = useState<HandoffOutcome>(initial)
  const buttonRef = useRef<HTMLButtonElement>(null)
  const provider = roomOtt(room.provider)
  const context = ottContext(provider)

  // 한 박자 늦춘다 — 방 주소로 옮겨 와 모달과 함께 처음 그려질 때는 다이얼로그가 여는 순간 제 초기
  // 포커스를 잡으므로, 같은 틱에 옮기면 그쪽에 덮인다.
  useEffect(() => {
    const timer = setTimeout(() => buttonRef.current?.focus(), 0)
    return () => clearTimeout(timer)
  }, [outcome])

  function handleOpenClick() {
    sendOpenRoom(room.roomId, ottUrl)
    setOutcome('done')
  }

  if (outcome === 'expired') {
    return (
      <PublicRoomView
        room={room}
        hint={<OttPassLine provider={provider} />}
        onClose={onClose}
        actions={
          <Button
            ref={buttonRef}
            type="button"
            width="100%"
            variant="primary"
            label={t('cowatch.handoff.expired', { context })}
            className={BUTTON}
            onClick={handleOpenClick}
          />
        }
      />
    )
  }

  return (
    <PublicRoomView
      room={room}
      hint={
        <>
          <p role="status" className="text-primary text-sm">
            {t('cowatch.handoff.done', { context })}
          </p>
          <OttPassLine provider={provider} />
        </>
      }
      onClose={onClose}
      actions={
        <>
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.roomModal.toList')}
            className={`${BUTTON} ${SECONDARY_SURFACE}`}
            onClick={onClose}
          />
          <div className="flex-1">
            <Button
              ref={buttonRef}
              type="button"
              width="100%"
              variant="primary"
              label={t('cowatch.handoff.reopen')}
              className={BUTTON}
              onClick={() => sendOpenRoom(room.roomId, ottUrl)}
            />
          </div>
        </>
      }
    />
  )
}
