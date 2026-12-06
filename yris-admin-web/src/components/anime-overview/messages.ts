import { describeLaunchFailure } from '@/api/job-launch'
import { ApiError } from '@/lib/fetch-client'
import { formatTimestamp } from './job-display'

/**
 * 개요 탭 화면 문구. 스펙의 문구 표가 원천이고, 코드에서는 이 파일이 그 표다 —
 * 같은 문장이 여러 컴포넌트에 흩어지면 표와 어긋난 사본이 남는다.
 */
export const OVERVIEW_MESSAGES = {
  loading: '불러오는 중',
  onboardingIncomplete: '온보딩 미완 — 성공한 실행이 아직 없습니다',
  launchLockedByActiveJob: '실행 중인 잡이 있어 발주할 수 없습니다',
  reflectionHint:
    '1화~진행 회차를 다시 접으며 미소화 전부를 소화합니다 — 새 회차는 만들지 않습니다',
  reflectionWithoutProgress:
    '반영할 회차가 없습니다 — 성공한 실행이 아직 없습니다',
  retryLockedByProgress:
    '이미 그 구간까지 만들어졌습니다 — 새 구간은 잡 실행 페이지에서',
  retryLockedByLaterSuccess:
    '이후 성공한 실행이 있습니다 — 다시 반영하려면 「반영 실행」을 누르세요',
  factApplyRetryLockedByLaterSuccess:
    '이후 성공한 실행이 원천 사실 명령을 소화했습니다 — 새로 고친 사실은 사실 목록의 「사실만 반영」으로',
  commandCancelConflict:
    '이미 반영된 명령입니다 — 되돌리려면 반대 방향 교정을 새로 적재하세요',
  emptyJobs: '실행 이력이 없습니다',
  emptyCommands: '미소화 명령이 없습니다',
  notRegistered: '미등록',
}

/** 취소 접수 표시. 재요청에도 최초 스탬프가 오므로 같은 문장이 반복 표시된다. */
export function formatCancelStamp(requestedBy: string, requestedAt: string) {
  return `취소 요청됨 · ${requestedBy} · ${formatTimestamp(requestedAt)}`
}

/**
 * 반영 실행 실패 안내. 이 버튼은 구간을 보내지 않으므로 회차 구간 거절의 사유는 하나뿐이다 —
 * 성공한 실행이 없어 서버가 고정할 구간이 없다. 범용 문구로 두면 고칠 구간이 없는 사람에게
 * 구간을 고치라고 말하게 된다.
 */
export function describeReflectionFailure(error: unknown) {
  if (error instanceof ApiError && error.type === 'invalid-episode-range') {
    return OVERVIEW_MESSAGES.reflectionWithoutProgress
  }
  return describeLaunchFailure(error)
}

/** 「사실만 반영」 발주 실패 안내 — 사실 목록의 발주 막대와 실행 이력의 재시도가 같이 쓴다. */
export function describeFactApplyFailure(error: unknown) {
  return describeLaunchFailure(error)
}

/** 명령 취소 실패 안내 — 409(이미 소화)만 다른 조치를 안내한다. */
export function describeCommandCancelFailure(error: unknown) {
  if (error instanceof ApiError && error.type === 'command-consumed') {
    return OVERVIEW_MESSAGES.commandCancelConflict
  }
  return '명령 취소에 실패했습니다'
}

/** 잡 취소 실패 안내 — 종단된 잡은 취소할 것이 남아 있지 않다. */
export function describeJobCancelFailure(error: unknown) {
  if (error instanceof ApiError && error.type === 'job-terminal') {
    return '이미 끝난 잡이라 취소할 수 없습니다'
  }
  return '잡 취소 요청에 실패했습니다'
}
