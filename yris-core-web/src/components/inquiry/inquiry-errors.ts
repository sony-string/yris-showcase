import { isApiError } from '@/lib/api-client'
import { ERROR_TYPES } from '@/schemas/problem-detail'

/**
 * 접수·조회 실패를 화면 문구로 옮긴다.
 *
 * 분기는 **오류 카탈로그 슬러그만** 본다 — 서버가 준 문장을 그대로 띄우면 표시 언어를 따라가지
 * 못하고, 상태 코드만 보면 같은 400 안의 서로 다른 사정이 한 문구로 뭉개진다.
 *
 * 429의 재시도 대기 시간은 쓰지 않는다. 공용 fetch 래퍼가 응답 헤더를 예외에 싣지 않아서인데,
 * 대기 시간을 보여 줄 필요가 생기면 래퍼를 고치는 쪽이 맞다 — 여기서 응답을 다시 읽으면
 * 오류 처리 경로가 두 벌이 된다.
 */
export function inquiryErrorKey(error: unknown): string {
  if (!isApiError(error)) return 'common.error.temporary'
  switch (error.type) {
    case ERROR_TYPES.invalidRequest:
      return 'support.error.invalid'
    // 여기 닿았다는 것은 자동 refresh 1회까지 실패했다는 뜻이다 — 다시 로그인하는 수밖에 없다.
    case ERROR_TYPES.unauthenticated:
      return 'support.error.sessionExpired'
    case ERROR_TYPES.inquiryCategoryNotFound:
      return 'support.error.unavailable'
    case ERROR_TYPES.rateLimited:
      return 'support.error.rateLimited'
    default:
      return 'common.error.temporary'
  }
}

/** 폼을 여는 사이 카테고리가 숨겨진 경우 — 목록을 다시 받아야 화면이 사실과 맞는다. */
export function isCategoryNotFound(error: unknown): boolean {
  return isApiError(error) && error.type === ERROR_TYPES.inquiryCategoryNotFound
}
