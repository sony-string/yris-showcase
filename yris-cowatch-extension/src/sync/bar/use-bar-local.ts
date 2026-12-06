import { useState, type KeyboardEvent } from 'react'
import type { SyncView } from '@/sync/engine/types'
import type { BarModel, SyncBarState } from '@/sync/bar/bar-model'
import { REVOKED_MS, activeNotice, isNoticeDrawn } from '@/sync/bar/pick-bar'

/*
 * 싱크 바 컴포넌트 로컬 상태(SPEC-FDH-233-sync-bar §5). 모두 `SyncBar` 한 방 인스턴스에 산다 —
 * 지금 방이 바뀌면 `SyncBar`가 방 키로 다시 만들어 함께 지운다. 표시 시간은 `view.nowMs`로 잰다
 * (따로 타이머를 두지 않음, §2 「읽는 값과 부르는 함수」).
 */

/**
 * Snapped·AheadSnapped 시각을 그 안내를 처음 그린 순간의 기준 위치로 고정한다(§2 「짧은 안내」).
 *
 * 안내 조건이 참이어도 더 위 변형이 윗줄을 가리는 동안은 고정하지 않는다. 그래서 고르기 전에는
 * 고정값(`noticeTimeMs`, 없으면 null — `pickBar`가 지금 기준 위치를 쓴다)을 주고, 고른 뒤
 * `fixIfDrawn(model)`을 렌더 중에 불러 처음 그린 그 렌더의 기준 위치로 고정한다. 안내가 끝나면 지운다.
 */
export function useNoticeTime(view: SyncView | null): {
  noticeTimeMs: number | null
  fixIfDrawn(model: BarModel | null): void
} {
  const key = activeNotice(view)?.key ?? null
  const referenceMs = view?.room?.referenceMs ?? 0
  const [fixed, setFixed] = useState<{ key: string; ms: number } | null>(null)

  if (key === null && fixed !== null) setFixed(null)

  return {
    noticeTimeMs: key !== null && fixed?.key === key ? fixed.ms : null,
    fixIfDrawn(model) {
      if (key !== null && fixed?.key !== key && isNoticeDrawn(model)) {
        setFixed({ key, ms: referenceMs })
      }
    },
  }
}

/**
 * 옛 방장의 HostRevoked 시작 시각(§2 「방장이 바뀐 옛 방장」). 지금 방 안에서 `role`이 host →
 * participant로 바뀐 그 `v.nowMs`부터 `REVOKED_MS` 동안이다. 방 인스턴스의 첫 `v`는 직전 역할이라
 * 바뀜으로 세지 않는다(지금 방이 바뀐 뒤). `v`가 잠깐 비면 직전 역할을 그대로 둔다.
 *
 * 다시 방장이 되면 지운다. 그린 HostRevoked가 끝나면(시간이 지나거나 더 위 변형이 가리면) 고른 뒤
 * `settle(model)`이 지운다(§5).
 */
export function useRevokedSince(view: SyncView | null): {
  revokedSinceMs: number | null
  settle(model: BarModel | null): void
} {
  const role = view?.role ?? null
  const nowMs = view?.nowMs ?? 0
  const [previousRole, setPreviousRole] = useState(role)
  const [revoked, setRevoked] = useState<{
    sinceMs: number
    drawn: boolean
  } | null>(null)

  if (role !== null && role !== previousRole) {
    setPreviousRole(role)
    if (previousRole === 'host' && role === 'participant') {
      setRevoked({ sinceMs: nowMs, drawn: false })
    } else if (role === 'host') {
      setRevoked(null)
    }
  }

  return {
    revokedSinceMs: revoked?.sinceMs ?? null,
    settle(model) {
      if (revoked === null) return
      const isDrawn = model?.state === 'HostRevoked'
      if (isDrawn && !revoked.drawn) setRevoked({ ...revoked, drawn: true })
      const isOver = revoked.drawn || nowMs - revoked.sinceMs >= REVOKED_MS
      if (!isDrawn && isOver) setRevoked(null)
    },
  }
}

/**
 * 카드 버튼을 키보드로 누르고 있을 때의 되풀이 입력(`event.repeat` 참)을 버린다 — 누름 한 번에
 * 동작 함수를 한 번만 부른다(§2 「카드 버튼」, 계약 1-4 수신 상한). 버튼의 `onKeyDown`에 둔다.
 * 브라우저는 Enter를 누르고 있으면 되풀이 입력마다 버튼을 누르므로 그 기본 동작을 막는다. Space는
 * 뗄 때 한 번만 누르지만 같은 규칙으로 막아 둔다.
 */
export function ignoreKeyRepeat(event: KeyboardEvent): void {
  if (event.repeat && (event.key === 'Enter' || event.key === ' ')) {
    event.preventDefault()
  }
}

/** polite 영역에 넣은 문구 하나. `seq`는 넣을 때마다 늘어 그리는 쪽이 새 노드로 넣게 한다. */
export interface Announcement {
  text: string
  seq: number
}

/** 변형이 바뀐 순간 넣을 문구 후보. `fallback`은 `text`가 직전에 넣은 문구와 같을 때 넣는다. */
export interface AnnouncementInput {
  text: string
  fallback: string | null
  isAlert: boolean
}

/**
 * 숨은 polite 영역에 넣을 문구(§2 「접근성」). 고른 변형이 바뀐 그 순간의 값만 한 번 넣고, 같은
 * 변형 안에서 매초 바뀌는 숫자는 다시 넣지 않는다. 직전에 넣은 문구와 같으면 `fallback`(카드
 * 본문)을 넣는다(HostGone → HostGoneSoon). 경고 카드(`role="alert"`)는 넣지 않고 영역을 그대로
 * 둔다. 변형이 바뀔 때마다 `seq`가 늘어, 같은 글이 다시 들어와도 다시 읽힌다.
 */
export function useAnnouncement(
  state: SyncBarState | null,
  { text, fallback, isAlert }: AnnouncementInput,
): Announcement {
  const [announced, setAnnounced] = useState<
    Announcement & { state: SyncBarState | null }
  >({ state, text: '', seq: 0 })

  if (state !== announced.state) {
    const next = text === announced.text && fallback !== null ? fallback : text
    setAnnounced(
      isAlert
        ? { ...announced, state }
        : { state, text: next, seq: announced.seq + 1 },
    )
  }
  return announced
}
