import { useTranslation } from 'react-i18next'
import { Spinner } from '@astryxdesign/core/Spinner'
import { EntryEndedScreen } from '@/components/handoff/EntryEndedScreen'
import { IntroScreen } from '@/components/handoff/IntroScreen'
import { RejoinWaitScreen } from '@/components/handoff/RejoinWaitScreen'
import { ReconsentScreen } from '@/components/handoff/ReconsentScreen'
import { RetryScreen } from '@/components/handoff/RetryScreen'
import { SignInScreen } from '@/components/handoff/SignInScreen'
import { useRejoinWait } from '@/hooks/use-room-picker'
import { retryAuth } from '@/lib/auth/get-access-token'
import { retryRoomPick } from '@/lib/handoff/room-picker'

/*
 * ext-handoff(FDH-271) 화면 여섯(SPEC-FDH-234-ext-handoff §3.1). 표시 규칙(어느 상태에 어느 화면이
 * 보이는가)은 골격 `selectPanelScreen`이 정한다.
 */

/**
 * P00 서비스 소개·「YRIS에서 방 고르기」. 회원 ↔ 비회원으로 바뀌어 새 신원의 참여 목록을 확인하는 동안은 로딩이고,
 * 웹 로그인 뒤 보던 방에 다시 참여하기를 기다리는 중이면 소개 대신 「로그인했어요」 대기 화면이다.
 */
export function IntroSlot() {
  const { t } = useTranslation()
  const wait = useRejoinWait()
  if (wait !== null && wait.reason === null) {
    return (
      <div className="flex h-full items-center justify-center p-8">
        <Spinner label={t('panel.loading')} />
      </div>
    )
  }
  if (wait?.reason === 'login') {
    return <RejoinWaitScreen roomId={wait.roomId} title={wait.title} />
  }
  return <IntroScreen />
}

/** P24 「YRIS에서 로그인」. */
export function SignInSlot() {
  return <SignInScreen />
}

/** P25 「YRIS에서 동의하기」. */
export function ReconsentSlot() {
  return <ReconsentScreen />
}

function handleAuthRetry(): void {
  void retryAuth().catch((error: unknown) => {
    console.warn('[yris] 재발급 다시 시도 실패', error)
  })
}

/** P26 연결 실패 「다시 시도」 — 재발급을 1회 다시 부른다. */
export function RetrySlot() {
  return <RetryScreen code="P26" onRetry={handleAuthRetry} />
}

/** 고르기 결과 「방이 끝났어요」. */
export function EntryEndedSlot() {
  return <EntryEndedScreen />
}

/** 고르기 결과 「다시 시도」 — 같은 고르기를 다시 한다. */
export function EntryErrorSlot() {
  return <RetryScreen code="다시 시도" onRetry={retryRoomPick} />
}
