/**
 * 방 입력값 검사 — 방 제목과 비밀번호. 서버 규칙과 같은 기준이라 여기를 지난 값은 형식 오류가 나지
 * 않는다.
 */

export const ROOM_TITLE_MAX_LENGTH = 50

const JOIN_CODE_PATTERN = /^[A-Za-z0-9]{4,20}$/
const TITLE_FORBIDDEN_PATTERN = /[\p{Cc}\p{Zl}\p{Zp}]/u
const ROOM_ID_PATTERN = /^r_[0-9a-f]{32}$/

/** 방 제목 — 앞뒤 공백을 걷은 뒤 코드 포인트 1~50, 제어 문자·줄·문단 구분자는 거부. */
export function isValidRoomTitle(value: string): boolean {
  const trimmed = value.trim()
  const length = [...trimmed].length
  return (
    length >= 1 &&
    length <= ROOM_TITLE_MAX_LENGTH &&
    !TITLE_FORBIDDEN_PATTERN.test(trimmed)
  )
}

/** 비밀번호 — 영문·숫자 4~20자. 앞뒤 공백을 걷지 않는다(공백이 있으면 틀린 값이다). */
export function isValidJoinCode(value: string): boolean {
  return JOIN_CODE_PATTERN.test(value)
}

/** 방 ID 형식 — 틀리면 조회하지 않고 없는 방으로 본다. */
export function isRoomIdFormat(roomId: string): boolean {
  return ROOM_ID_PATTERN.test(roomId)
}
