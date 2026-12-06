/**
 * 닉네임 변경 폼의 저장 가능 판정 (SPEC-FDH-294-admin-fe §2 변경 입력 · US-3.3).
 *
 * 화면이 막는 것은 「바꿀 것이 없음」과 「사유 없음」뿐이다. 닉네임 **형식**은 검사하지 않는다 —
 * 형식의 정본은 서버이고(SD-4), 화면이 두 번째 사본을 들면 어긋난 쪽이 「눌리는데 400이 나는 버튼」
 * 이나 「서버는 받는데 막힌 버튼」을 만든다.
 */

/** 사유 상한 — 앞뒤 공백을 뺀 UTF-16 길이(Java `String.length()`와 같다). */
export const REASON_MAX_LENGTH = 200

/** 꺼진 이유 줄 — 맞는 것마다 한 줄씩, 이 순서로 보인다. */
export type BlockedReason = 'same-nickname' | 'reason-empty'

export interface NicknameFormInput {
  nickname: string
  reason: string
  /** 지금 상세 응답의 닉네임 — 글자 그대로 비교한다. */
  currentNickname: string
  isSaving: boolean
}

export interface NicknameFormState {
  canSave: boolean
  /** 새 닉네임 칸 아래 「지금 닉네임과 같아요」. */
  isSameNickname: boolean
  /** 글자 수를 오류색으로 바꾸고 상한 문구를 보인다. */
  isReasonTooLong: boolean
  /** 앞뒤 공백을 뺀 사유 길이 — 글자 수 표시와 상한 판정이 같은 값을 본다. */
  reasonLength: number
  blockedReasons: BlockedReason[]
}

export function reasonLength(reason: string): number {
  return reason.trim().length
}

export function evaluateNicknameForm({
  nickname,
  reason,
  currentNickname,
  isSaving,
}: NicknameFormInput): NicknameFormState {
  const length = reasonLength(reason)
  const isNicknameEmpty = nickname === ''
  const isSameNickname = !isNicknameEmpty && nickname === currentNickname
  const isReasonEmpty = length === 0
  const isReasonTooLong = length > REASON_MAX_LENGTH

  const blockedReasons: BlockedReason[] = []
  if (isSameNickname) blockedReasons.push('same-nickname')
  if (isReasonEmpty) blockedReasons.push('reason-empty')

  return {
    canSave:
      !isNicknameEmpty &&
      !isSameNickname &&
      !isReasonEmpty &&
      !isReasonTooLong &&
      !isSaving,
    isSameNickname,
    isReasonTooLong,
    reasonLength: length,
    blockedReasons,
  }
}
