import { ApiError, apiSend } from '@/lib/fetch-client'
import type { JobLaunchRequest } from '@/schemas/job-launch'

/**
 * 거절 사유별 문면. 서버는 사유를 오류 카탈로그의 슬러그로 말하고, 문구는 화면이 정한다.
 * 모르는 슬러그와 5xx는 일반 실패 문구로 떨어진다 — 카탈로그가 늘어도 화면이 침묵하지 않는다.
 * 생성 화면·개요 반영 실행·재시도·「사실만 반영」이 이 표 하나를 쓴다.
 */
const LAUNCH_FAILURE_MESSAGES: Record<string, string> = {
  'invalid-episode-range': '회차 범위가 올바르지 않습니다 — 입력을 확인하세요',
  'anime-ineligible':
    '이 작품은 지금 발주할 수 없습니다 — 작품 관리에서 등록 상태를 확인하세요',
  'active-job-exists': '실행 중인 잡이 있어 발주할 수 없습니다',
  'not-found': '작품을 찾을 수 없습니다 — 목록을 다시 불러오세요',
  'invalid-request': '요청 형식이 올바르지 않아 발주하지 못했습니다',
  'no-pending-fact-commands':
    '반영할 원천 사실 명령이 없습니다 — 이미 소화·취소됐거나 성공한 실행이 아직 없습니다',
}

const GENERIC_LAUNCH_FAILURE_MESSAGE =
  '발주에 실패했습니다 — 입력을 확인하고 잠시 후 다시 시도하세요'

/**
 * 발주 실패를 화면 문구로 옮긴다.
 *
 * 슬러그를 못 읽은 실패(본문 없는 5xx·네트워크 장애)도 여기로 들어와 일반 문구가 된다 —
 * 래퍼가 던지는 오류 메시지는 진단용이라 그대로 그리지 않는다.
 */
export function describeLaunchFailure(error: unknown): string {
  if (!(error instanceof ApiError) || error.type === null) {
    return GENERIC_LAUNCH_FAILURE_MESSAGE
  }
  return LAUNCH_FAILURE_MESSAGES[error.type] ?? GENERIC_LAUNCH_FAILURE_MESSAGE
}

/**
 * 반영 실행 본문 — 증분을 명시하고 구간은 서버에 맡긴다.
 *
 * 본문 없이 보내면 서버가 증분을 판별해도 끝이 소스 최신이라 아직 만들지 않은 회차까지 만들고,
 * 화면이 1화~진행 회차를 직접 실으면 시작 1이 온보딩으로 판별돼 명령이 소화되지 않는다.
 * 끝을 서버가 정하게 두는 것은 폴링으로 들고 있는 진행 회차가 발주 시점보다 늦을 수 있어서다.
 */
export const REFLECTION_REQUEST: JobLaunchRequest = { jobType: 'incremental' }

/** 「사실만 반영」 본문 — 원천 사실 명령만 소화하고 뷰는 다시 만들지 않는다. */
export const FACT_APPLY_REQUEST: JobLaunchRequest = { jobType: 'fact_apply' }

/**
 * 잡 발주. 성공은 빈 바디 200이라 읽을 값이 없다 — 잡은 비동기로 만들어져 이 시점에 식별자가
 * 없고, 화면은 실행 이력을 다시 읽는다.
 *
 * 본문을 주지 않으면 바디 없이 보낸다(개요 재시도의 생략 발주). 작품 번호는 문자열로 들고 있는
 * 화면도 있어 숫자로 접어 같은 경로를 만든다.
 */
export function launchJob(
  animeId: number | string,
  request?: JobLaunchRequest,
) {
  return apiSend(`/v1/anime/${Number(animeId)}/jobs`, {
    method: 'POST',
    body: request,
  })
}
