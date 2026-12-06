import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useQueryClient } from '@tanstack/react-query'
import { roomQueryOptions } from '@/api/cowatch-rooms'
import { track } from '@/lib/analytics'
import { isApiError } from '@/lib/api-client'
import { ensureBootSession } from '@/lib/boot-session'
import {
  probeExtension,
  probeForRoom,
  type RoomProbeResult,
} from '@/lib/cowatch-extension'
import {
  CHECK_INTERVAL_MS,
  UPDATE_WAIT_MS,
  requestUpdate,
} from '@/lib/cowatch-extension-update'
import {
  endedRoute,
  installReasonFor,
  type InstallReason,
} from '@/lib/cowatch-handoff-routes'
import {
  unsupportedRouteFor,
  type HandoffTarget,
} from '@/lib/cowatch-handoff-target'
import { readCowatchIdentity } from '@/lib/cowatch-identity'
import type { OttProvider } from '@/lib/cowatch-ott'
import { useAuthStore } from '@/stores/auth-store'

/**
 * `install` 설치 필요(W10) · `update` 업데이트 필요(U1) · `updating` 업데이트하는 중(U2) ·
 * `update-failed` 새 버전을 받지 못함(U3) · `reload` 새로고침 필요(R) · `confirmed` 설치 확인(W11)
 */
export type InstallView =
  'install' | 'update' | 'updating' | 'update-failed' | 'reload' | 'confirmed'

/** 「다시 확인」 결과 한 줄 — `not-found` 아직 확장 없음 · `still-outdated` 아직 옛 버전. */
export type InstallNotice = 'not-found' | 'still-outdated' | null

/** 확인이 막힌 결과 — 설치 안내에 남거나 다른 안내로 바꾼다. */
type BlockedResult = 'missing' | 'outdated' | 'web-outdated'

interface FlowState {
  view: InstallView
  notice: InstallNotice
  /** U2 첫 단계 「끝났어요」 — 확장이 새 버전을 받았다고 답했다. */
  updateAcknowledged: boolean
  /** 누른 「다시 확인」의 결과를 기다리는 중. */
  isChecking: boolean
}

/** 방확인 결과 — `live` W11로 · `ended` 끝난 방 화면으로. */
type ConfirmOutcome = 'live' | 'ended'

function initialView(reason: InstallReason | undefined): InstallView {
  if (reason === 'update') return 'update'
  if (reason === 'reload') return 'reload'
  return 'install'
}

/** 확인 결과 → 화면(SPEC §5.1). null은 그대로. `ready`는 화면이 아니라 방확인이다. */
const TRANSITIONS: Record<
  Exclude<InstallView, 'confirmed'>,
  Record<BlockedResult, InstallView | null>
> = {
  install: { missing: null, outdated: 'update', 'web-outdated': 'reload' },
  update: { missing: 'install', outdated: null, 'web-outdated': 'reload' },
  updating: { missing: null, outdated: null, 'web-outdated': null },
  'update-failed': {
    missing: 'install',
    outdated: null,
    'web-outdated': 'reload',
  },
  reload: { missing: 'install', outdated: 'update', 'web-outdated': null },
}

interface ControllerOptions {
  view: InstallView
  /** 넘기려던 방의 OTT — 확인 결과를 이 OTT 기준으로 바꾼다(LD-17). 모르면 null(넷플릭스 방과 같은 판정). */
  provider: OttProvider | null
  onState: (state: FlowState) => void
  confirm: () => Promise<ConfirmOutcome>
  leaveToEnded: () => void
  leaveToUnsupported: () => void
}

/**
 * 설치 안내의 확인 반복·업데이트 대기를 쥐는 조각 — 화면 하나가 떠 있는 동안만 산다.
 *
 * 확인은 겹쳐 보내지 않는다. 앞 확인이 끝나고 1초 뒤에 다음을 보내고, 탭이 숨겨진 동안은 보내지 않으며,
 * 다시 보이면 곧바로 보낸다. 통과하면 방확인을 거쳐 W11이 되거나 끝난 방 화면으로 떠나고, 그 뒤로는
 * 확인하지 않는다. 버린 뒤(`dispose`)에 온 결과는 모두 버린다.
 */
function createInstallController(options: ControllerOptions) {
  let state: FlowState = {
    view: options.view,
    notice: null,
    updateAcknowledged: false,
    isChecking: false,
  }
  /** `checking` 확인 반복 중 · `confirming` 방확인 중 · `stopped` W11이거나 떠났음 · `disposed` 버림 */
  let phase: 'checking' | 'confirming' | 'stopped' | 'disposed' = 'checking'
  /**
   * 통과 전에 본 마지막 막힘 — 처음부터 확장이 있던 방문은 설치를 마친 것이 아니라서, 막힘을 본 뒤
   * 통과했을 때만 설치(또는 업데이트) 완료로 센다.
   */
  let blockedBy: 'missing' | 'update' | null = null
  let pending: Promise<RoomProbeResult> | null = null
  let nextTimer: ReturnType<typeof setTimeout> | undefined
  let updateTimer: ReturnType<typeof setTimeout> | undefined
  let updateToken = 0

  function emit(patch: Partial<FlowState>) {
    if (phase === 'disposed') return
    state = { ...state, ...patch }
    options.onState(state)
  }

  /** 업데이트 대기를 끝낸다 — 그 뒤에 온 업데이트 응답과 상한 타이머는 버린다. */
  function endUpdateWait() {
    updateToken += 1
    clearTimeout(updateTimer)
  }

  function changeView(view: InstallView) {
    if (view === state.view) return
    if (state.view === 'updating') endUpdateWait()
    emit({ view, notice: null, updateAcknowledged: false })
  }

  function isVisible() {
    return document.visibilityState !== 'hidden'
  }

  function scheduleNext() {
    clearTimeout(nextTimer)
    if (phase !== 'checking' || pending !== null || !isVisible()) return
    nextTimer = setTimeout(() => void probe(), CHECK_INTERVAL_MS)
  }

  /**
   * 확인 1회 — 진행 중인 확인이 있으면 새로 보내지 않고 그 결과를 쓴다. 결과는 방 OTT 기준으로 바꾼다 — TVING
   * 방이면 규약 2 확장은 「업데이트」에 머문다.
   */
  function probe(): Promise<RoomProbeResult> {
    if (pending !== null) return pending
    clearTimeout(nextTimer)
    const current = probeExtension().then((raw) => {
      const result = probeForRoom(raw, options.provider)
      pending = null
      if (phase === 'checking') apply(result)
      scheduleNext()
      return result
    })
    pending = current
    return current
  }

  function apply(result: RoomProbeResult) {
    if (result === 'unsupported') {
      phase = 'stopped'
      options.leaveToUnsupported()
      return
    }
    if (result === 'ready') {
      if (blockedBy !== null) {
        track('extension_install_complete', { install_reason: blockedBy })
        blockedBy = null
      }
      void confirm()
      return
    }
    if (result === 'missing') blockedBy = 'missing'
    if (result === 'outdated') blockedBy = 'update'
    if (state.view === 'confirmed') return
    const next = TRANSITIONS[state.view][result]
    if (next !== null) changeView(next)
  }

  /** 방확인 — 지금 화면을 둔 채 방을 확인하고 W11로 바꾸거나 끝난 방 화면으로 떠난다. */
  async function confirm() {
    phase = 'confirming'
    clearTimeout(nextTimer)
    endUpdateWait()
    const outcome = await options.confirm()
    if (phase !== 'confirming') return
    phase = 'stopped'
    if (outcome === 'ended') {
      options.leaveToEnded()
      return
    }
    changeView('confirmed')
  }

  return {
    start() {
      document.addEventListener('visibilitychange', handleVisibilityChange)
      void probe()
    },
    dispose() {
      phase = 'disposed'
      clearTimeout(nextTimer)
      endUpdateWait()
      document.removeEventListener('visibilitychange', handleVisibilityChange)
    },
    async recheck() {
      if (phase !== 'checking') return
      const viewAtClick = state.view
      emit({ isChecking: true })
      const result = await probe()
      emit({ isChecking: false })
      if (phase !== 'checking' || state.view !== viewAtClick) return
      if (viewAtClick === 'install' && result === 'missing') {
        emit({ notice: 'not-found' })
      } else if (viewAtClick === 'update-failed' && result === 'outdated') {
        emit({ notice: 'still-outdated' })
      }
    },
    startUpdate() {
      if (phase !== 'checking' || state.view !== 'update') return
      changeView('updating')
      const token = updateToken
      updateTimer = setTimeout(() => {
        if (token === updateToken) changeView('update-failed')
      }, UPDATE_WAIT_MS)
      void requestUpdate().then((result) => {
        if (token !== updateToken || phase !== 'checking') return
        if (result === 'update_available') {
          emit({ updateAcknowledged: true })
        } else {
          changeView('update-failed')
        }
      })
    },
    restart(result: BlockedResult) {
      if (phase === 'disposed') return
      endUpdateWait()
      phase = 'checking'
      emit({
        view: initialView(installReasonFor(result)),
        notice: null,
        updateAcknowledged: false,
        isChecking: false,
      })
      void probe()
    },
  }

  function handleVisibilityChange() {
    if (!isVisible()) {
      clearTimeout(nextTimer)
      return
    }
    if (phase === 'checking') void probe()
  }
}

type InstallController = ReturnType<typeof createInstallController>

/**
 * `/cowatch/install`의 화면 상태 — 첫 그림, 1초 확인, 방확인, 업데이트 대기(SPEC §5.1).
 *
 * 첫 화면은 주소의 `reason`으로 그리고 곧바로 확장을 확인한다. 화면 상태는 저장하지 않는다 — 주소 인자가
 * 바뀌면 부른 쪽이 `key`로 새로 마운트한다.
 *
 * @param target 주소에서 읽은 대상 — 방이면 확인 통과 때 방을 다시 받아 본다
 * @param reason 첫 화면 힌트(확인 결과가 이긴다)
 * @param provider 주소의 `ott`로 안 방 OTT — TVING·쿠팡플레이면 확인 결과를 그 OTT 기준으로 본다(없으면 null)
 * @return `restart` 입장 클릭의 새 확인이 막혔을 때 그 결과의 안내로 다시 시작한다 — 같은 주소로
 *   옮겨 가면 라우트가 다시 마운트되지 않는다
 */
export function useInstallFlow(
  target: HandoffTarget,
  reason: InstallReason | undefined,
  provider: OttProvider | null = null,
) {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [state, setState] = useState<FlowState>(() => ({
    view: initialView(reason),
    notice: null,
    updateAcknowledged: false,
    isChecking: false,
  }))
  const controller = useRef<InstallController | null>(null)
  const roomId = target.kind === 'room' ? target.roomId : null
  const targetKind = target.kind

  useEffect(() => {
    const confirmRoom = async (): Promise<ConfirmOutcome> => {
      if (roomId === null) return 'live'
      if (!useAuthStore.getState().isSessionResolved) {
        await ensureBootSession(true)
      }
      // 회원도 비회원도 아니면 방을 받을 수 없다 — W11 입장 버튼이 방 모달로 보내 나이 질문부터 연다.
      if (readCowatchIdentity() === null) return 'live'
      try {
        const room = await queryClient.fetchQuery({
          ...roomQueryOptions(roomId),
          staleTime: 0,
        })
        return room.status === 'ENDED' ? 'ended' : 'live'
      } catch (error) {
        // 그 밖의 실패는 W11에 실패 칸으로 보인다(방 카드가 같은 캐시를 읽는다).
        return isApiError(error) && error.status === 404 ? 'ended' : 'live'
      }
    }
    const current = createInstallController({
      view: initialView(reason),
      provider,
      onState: setState,
      confirm: confirmRoom,
      leaveToEnded: () => {
        if (roomId !== null) {
          void navigate({ ...endedRoute(roomId), replace: true })
        }
      },
      leaveToUnsupported: () => {
        const subject: HandoffTarget =
          roomId !== null
            ? { kind: 'room', roomId }
            : targetKind === 'creating'
              ? { kind: 'creating' }
              : { kind: 'none' }
        void navigate({ ...unsupportedRouteFor(subject), replace: true })
      },
    })
    controller.current = current
    current.start()
    return () => {
      current.dispose()
      controller.current = null
    }
  }, [navigate, provider, queryClient, reason, roomId, targetKind])

  const recheck = useCallback(() => void controller.current?.recheck(), [])
  const startUpdate = useCallback(() => controller.current?.startUpdate(), [])
  const restart = useCallback(
    (result: BlockedResult) => controller.current?.restart(result),
    [],
  )

  return { ...state, recheck, startUpdate, restart }
}
