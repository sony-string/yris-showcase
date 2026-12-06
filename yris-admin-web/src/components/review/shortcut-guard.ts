/**
 * 단축키 가드 — 무엇을 처리하고 무엇을 흘려보낼지.
 *
 * 물리 키 위치(`event.code`)로 판정한다. 한글 입력 상태에서는 `event.key`가 자모라 배치로
 * 잡을 수 없다. 차단은 타이핑 자리와 열린 모달까지고, 체크박스·라디오·드롭다운은 차단하지
 * 않는다 — 순차 검수 중에 켠 직후 바로 동작해야 한다.
 */
export type ShortcutAction = 'prevBlock' | 'nextBlock' | 'approve' | 'compose'

const KEY_ACTIONS: Record<string, ShortcutAction> = {
  KeyJ: 'prevBlock',
  KeyK: 'nextBlock',
  KeyA: 'approve',
  KeyR: 'compose',
}

export interface ShortcutEventLike {
  code: string
  metaKey: boolean
  ctrlKey: boolean
  altKey: boolean
  isComposing: boolean
  target: EventTarget | null
}

/** 글자를 받는 자리인가 — 체크박스·라디오는 글자를 받지 않으므로 여기 걸리지 않는다. */
export function isTypingTarget(target: EventTarget | null) {
  if (!(target instanceof HTMLElement)) return false
  if (target.isContentEditable) return true
  if (target.tagName === 'TEXTAREA') return true
  if (target.tagName === 'INPUT') {
    const type = (target as HTMLInputElement).type
    return type !== 'checkbox' && type !== 'radio'
  }
  return false
}

export function resolveShortcut(
  event: ShortcutEventLike,
  isDialogOpen: boolean,
): ShortcutAction | null {
  if (event.metaKey || event.ctrlKey || event.altKey) return null
  // IME 조합 중의 키는 글자를 만드는 중이라 판정 키로 읽지 않는다.
  if (event.isComposing) return null
  if (isDialogOpen) return null
  if (isTypingTarget(event.target)) return null

  return KEY_ACTIONS[event.code] ?? null
}
