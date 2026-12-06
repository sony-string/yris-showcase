import { useCallback, useEffect, useState } from 'react'
import type { ShortcutAction } from './shortcut-guard'
import { resolveShortcut } from './shortcut-guard'

/** 단축키 켬/끔은 어드민 개인의 로컬 설정이다 — 같은 사람의 다음 방문까지 유지된다. */
export const SHORTCUTS_STORAGE_KEY = 'yris.review.shortcuts.v1'

function readStoredPreference() {
  try {
    // 기본값은 켜짐이다 — 저장된 값이 없으면 켠 채로 시작한다.
    return window.localStorage.getItem(SHORTCUTS_STORAGE_KEY) !== 'false'
  } catch {
    return true
  }
}

export function useShortcutToggle() {
  const [areEnabled, setEnabled] = useState(readStoredPreference)

  const changeEnabled = useCallback((next: boolean) => {
    setEnabled(next)
    try {
      window.localStorage.setItem(SHORTCUTS_STORAGE_KEY, String(next))
    } catch {
      // 저장이 막힌 브라우저에서도 이번 세션의 켬/끔은 그대로 동작한다.
    }
  }, [])

  return { areEnabled, changeEnabled }
}

/**
 * 검수 단축키 — J(이전 블록)·K(다음 블록)·A(승인)·R(적재 열기).
 *
 * 처리한 키만 기본 동작을 막는다. 열린 모달·타이핑 자리·조합 키·IME 조합은 가드가 흘려보낸다.
 */
export function useReviewShortcuts(
  areEnabled: boolean,
  onAction: (action: ShortcutAction) => void,
) {
  useEffect(() => {
    if (!areEnabled) return

    function handleKeyDown(event: KeyboardEvent) {
      const isDialogOpen = document.querySelector('dialog[open]') !== null
      const action = resolveShortcut(
        {
          code: event.code,
          metaKey: event.metaKey,
          ctrlKey: event.ctrlKey,
          altKey: event.altKey,
          isComposing: event.isComposing,
          target: event.target,
        },
        isDialogOpen,
      )
      if (!action) return

      event.preventDefault()
      onAction(action)
    }

    document.addEventListener('keydown', handleKeyDown)
    return () => document.removeEventListener('keydown', handleKeyDown)
  }, [areEnabled, onAction])
}
