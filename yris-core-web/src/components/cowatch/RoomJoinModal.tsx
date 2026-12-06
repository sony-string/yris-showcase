import {
  useEffect,
  useEffectEvent,
  useRef,
  useState,
  type FormEvent,
} from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { ChatBubbleIcon } from '@/components/CowatchIcons'
import { useExtensionProbe } from '@/hooks/use-extension-probe'
import { useRoomJoin, type ModalJoinResult } from '@/hooks/use-room-join'
import { isSupportedBrowser } from '@/lib/cowatch-extension'
import { ottContext, roomOtt, type OttProvider } from '@/lib/cowatch-ott'
import { ERROR_TYPES } from '@/schemas/problem-detail'
import type { RoomSnapshot } from '@/schemas/cowatch'
import { ChatJoinNotice } from './ChatJoinNotice'
import { CowatchTextField } from './CowatchTextField'
import { HandoffPanel } from './HandoffPanel'
import { ModalBanner } from './ModalBanner'
import { PrivateRoomView } from './PrivateRoomView'
import { PublicRoomView } from './PublicRoomView'
import { RoomKickedScreen, RoomNotFoundScreen } from './RoomStatusScreen'
import { OttPassLine } from './OttPassLine'
import { SECONDARY_SURFACE } from './modal-styles'

/** 시도 초과 응답에 기다릴 시간이 없을 때의 잠금 시간. */
const DEFAULT_RETRY_AFTER_MS = 60_000

/** 비활성은 시안 버튼 규칙대로 불투명도 40%다(Astryx 기본은 50%). */
const BUTTON = 'h-11 rounded-md px-4 text-base font-bold disabled:opacity-40'
const PRIVATE_BUTTON =
  'h-11 rounded-md px-4 text-lg font-medium disabled:opacity-40'

type View =
  | 'idle'
  | 'handoff'
  | 'wrongCode'
  | 'tooMany'
  | 'kicked'
  | 'notFound'
  | 'failed'

function toView(result: ModalJoinResult | null, isPrivate: boolean): View {
  if (result === null) return 'idle'
  if (result.kind !== 'rejected') {
    return result.kind === 'invalidCode' ? 'wrongCode' : 'handoff'
  }
  switch (result.errorType) {
    case ERROR_TYPES.joinConditionFailed:
      return 'wrongCode'
    case ERROR_TYPES.invalidRequest:
      return isPrivate ? 'wrongCode' : 'failed'
    case ERROR_TYPES.joinAttemptsExceeded:
      return 'tooMany'
    case ERROR_TYPES.kicked:
      return 'kicked'
    case ERROR_TYPES.roomNotFound:
      return 'notFound'
    default:
      return 'failed'
  }
}

/** 열리자마자 참여하는 까닭 — `RoomJoinModalProps.autoJoin`. */
export type AutoJoin = 'afterAgeCheck' | 'afterLogin'

interface RoomJoinModalProps {
  room: RoomSnapshot
  /** 모달 밖에서 끝난 참여의 결과 — 있으면 그 화면으로 연다. */
  initialResult: ModalJoinResult | null
  /** 확장 없이 채팅으로만 참여한다 — PC 크롬에서 설치 안내의 「채팅방만 이용하기」로 왔다. */
  isChatOnly?: boolean
  /**
   * 공개방이면 열리자마자 한 번 참여한다 — 나이 질문에 「네」라고 답했거나(`afterAgeCheck`) 확장 띠·채팅 화면
   * 「로그인」에서 돌아왔다(`afterLogin` — 이때만 사용자 활성화 없이도 확장에 방을 넘긴다).
   */
  autoJoin?: AutoJoin
  /** `autoJoin`을 받아 썼다(비번방이라 참여하지 않았어도) — 부른 쪽이 표시를 지워 다시 그려도 되풀이하지 않게 한다. */
  onAutoJoinConsumed?: () => void
  onClose: () => void
}

/**
 * 진행 중인 방의 모달 — 공개방은 요약과 「참여하기」(4a), 비번방은 비밀번호 칸이 있는 3a.
 *
 * 도착만으로 입장하지 않는다. 「참여하기」를 누르면 참여 훅이 확장 확인 결과를 보고 입장을 요청하며,
 * 결과(인계 완료·활성화 만료·거절)를 이 모달이 그린다. 강퇴·없는 방은 요약 없는 상태 화면이다.
 * 비밀번호는 이 컴포넌트 상태에만 있고, 빈 값이나 형식이 틀린 값으로 누르면 요청 없이 틀렸다고 보인다.
 *
 * 확장을 쓸 수 없는 환경(PC 크롬 계열이 아님)이면 주 버튼이 「채팅으로 참여」이고 안내 줄 대신 채팅 참여
 * 안내 상자가 뜬다 — 입장하면 참여 훅이 채팅 화면으로 옮긴다(SPEC-FDH-344-chat-web). 채팅으로만 참여하는
 * 길(`isChatOnly`)이면 PC 크롬에서도 같고, 안내는 「확장 없이 채팅으로만 참여해요」 한 줄이다.
 *
 * 나이 질문에 「네」라고 답했거나 확장 띠·채팅 화면 「로그인」에서 돌아와 열린 공개방은 「참여하기」를 누르지 않고 곧바로
 * 참여한다(채팅으로만 참여하는 길이면 채팅 화면으로 간다).
 * 비번방은 비밀번호를 받는다.
 *
 * 안내 문구는 방 OTT 문장이고(SD-3), TVING·쿠팡플레이 방이면 안내 줄 아래(4a)·비밀번호 칸 위(3a)에 이용권 줄을 둔다(SD-4).
 */
export function RoomJoinModal({
  room,
  initialResult,
  isChatOnly = false,
  autoJoin,
  onAutoJoinConsumed,
  onClose,
}: RoomJoinModalProps) {
  const { t } = useTranslation()
  const probe = useExtensionProbe()
  const [result, setResult] = useState(initialResult)
  const [password, setPassword] = useState('')
  const { join, isPending } = useRoomJoin(probe.awaitResult, setResult)
  const inputRef = useRef<HTMLInputElement>(null)
  const bannerRef = useRef<HTMLDivElement>(null)

  const isPrivate = room.visibility === 'PRIVATE'
  const provider = roomOtt(room.provider)
  const isChatJoin = isChatOnly || !isSupportedBrowser()
  const joinLabel = t(
    isChatJoin ? 'cowatch.room.chatJoin' : 'cowatch.room.join',
  )
  const joinIcon = isChatJoin ? (
    <ChatBubbleIcon className="size-[17px]" />
  ) : undefined
  const view = toView(result, isPrivate)
  const isLocked = view === 'tooMany'
  const isJoinDisabled = isPending || isLocked
  const retryAfterMs =
    result?.kind === 'rejected' ? result.retryAfterMs : undefined

  // 요청 중 「참여하기」가 비활성이 되며 포커스를 잃는다 — 결과 화면마다 포커스를 모달 안에 다시 둔다.
  useEffect(() => {
    if (view === 'wrongCode') inputRef.current?.focus()
    if (view === 'tooMany' || view === 'failed') bannerRef.current?.focus()
  }, [view, result])

  const runAutoJoin = useEffectEvent((source: AutoJoin) => {
    onAutoJoinConsumed?.()
    if (!isPrivate) startJoin(source === 'afterLogin')
  })
  const hasAutoJoined = useRef(false)
  useEffect(() => {
    if (autoJoin === undefined || hasAutoJoined.current) return
    hasAutoJoined.current = true
    runAutoJoin(autoJoin)
  }, [autoJoin])

  // 시도 초과는 서버가 알려준 시간이 지나면 풀린다 — 닫았다 다시 열면 타이머는 없고 다음 요청이 다시 막힌다.
  useEffect(() => {
    if (view !== 'tooMany') return
    const timer = setTimeout(
      () => setResult(null),
      retryAfterMs ?? DEFAULT_RETRY_AFTER_MS,
    )
    return () => clearTimeout(timer)
  }, [view, retryAfterMs])

  function startJoin(sendWithoutActivation: boolean) {
    if (isJoinDisabled) return
    setResult(null)
    join(
      {
        roomId: room.roomId,
        visibility: room.visibility,
        joinCode: isPrivate ? password : undefined,
        provider: room.provider,
      },
      'modal',
      { chatOnly: isChatOnly, sendWithoutActivation },
    )
  }

  function handleJoin() {
    startJoin(false)
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    handleJoin()
  }

  function handlePasswordChange(next: string) {
    setPassword(next)
    if (view === 'wrongCode') setResult(null)
  }

  if (view === 'notFound') return <RoomNotFoundScreen onClose={onClose} />
  if (view === 'kicked') return <RoomKickedScreen onClose={onClose} />
  if (result?.kind === 'done' || result?.kind === 'expired') {
    return (
      <HandoffPanel
        room={room}
        ottUrl={result.ottUrl}
        initial={result.kind}
        onClose={onClose}
      />
    )
  }

  const banner =
    view === 'tooMany' || view === 'failed' ? (
      <ModalBanner
        bannerRef={bannerRef}
        message={t(
          view === 'tooMany'
            ? 'cowatch.join.tooMany'
            : 'cowatch.error.retryLater',
        )}
      />
    ) : undefined

  if (isPrivate) {
    return (
      <PrivateRoomView room={room} banner={banner} onClose={onClose}>
        <form
          className="flex flex-col gap-3.5"
          onSubmit={handleSubmit}
          noValidate
        >
          {isChatJoin && (
            <ChatJoinHint isChatOnly={isChatOnly} provider={provider} />
          )}
          <OttPassLine provider={provider} />
          <CowatchTextField
            inputRef={inputRef}
            label={t('cowatch.join.password')}
            isLabelHidden
            isErrorSpaced
            value={password}
            onChange={handlePasswordChange}
            isDisabled={isLocked}
            error={view === 'wrongCode' ? t('cowatch.join.wrong') : undefined}
          />
          <div className="flex gap-2">
            <div className="flex-1">
              <Button
                type="button"
                variant="secondary"
                width="100%"
                label={t('cowatch.join.cancel')}
                className={`${PRIVATE_BUTTON} ${SECONDARY_SURFACE}`}
                onClick={onClose}
              />
            </div>
            <div className="flex-1">
              <Button
                type="submit"
                width="100%"
                variant="primary"
                label={joinLabel}
                icon={joinIcon}
                className={PRIVATE_BUTTON}
                isDisabled={isJoinDisabled}
                isLoading={isPending}
              />
            </div>
          </div>
        </form>
      </PrivateRoomView>
    )
  }

  return (
    <PublicRoomView
      room={room}
      banner={banner}
      hint={
        <>
          {isChatJoin ? (
            <ChatJoinHint isChatOnly={isChatOnly} provider={provider} />
          ) : (
            <p className="text-secondary text-sm">
              {t('cowatch.roomModal.joinHint', {
                context: ottContext(provider),
              })}
            </p>
          )}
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
              type="button"
              width="100%"
              variant="primary"
              label={joinLabel}
              icon={joinIcon}
              className={BUTTON}
              isDisabled={isJoinDisabled}
              isLoading={isPending}
              onClick={handleJoin}
            />
          </div>
        </>
      }
    />
  )
}

/** 채팅 참여 안내 — 채팅으로만 참여하는 길이면 확장 없이 참여한다는 한 줄, 아니면 환경별 안내 상자. */
function ChatJoinHint({
  isChatOnly,
  provider,
}: {
  isChatOnly: boolean
  provider: OttProvider | null
}) {
  const { t } = useTranslation()

  if (!isChatOnly) return <ChatJoinNotice provider={provider} />
  return (
    <p className="text-secondary text-sm">
      {t('cowatch.install.chatOnly.description')}
    </p>
  )
}
