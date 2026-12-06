/**
 * 방장 재생 조작 알림 줄(SPEC-FDH-376 §2 「알림 줄 만들기」) — 받은 동기화 상태로 「방장이 영상을 멈췄어요」 같은
 * 줄을 정한다. React·연결과 무관한 순수 모듈이고, 확장(`src/lib/chat/`)과 웹(`src/lib/cowatch/chat/`)에 같은
 * 파일을 둔다. 줄은 저장하지 않는다.
 *
 * - 기준: 화면을 연 뒤·다시 연결된 뒤 처음 받은 상태와 조회 응답은 기준만 바꾼다(`baseline`)
 * - 방송(`broadcast`)은 `changeVersion`이 기준보다 클 때만 줄을 정한다 — 주기 `tick`은 그대로라 줄이 없다
 * - 이동 줄은 바로 넣고, 2초 안의 다음 이동은 새 줄 대신 같은 `seekId`로 보내 그 줄의 시각만 바꾸게 한다
 * - 멈춤은 1초 기다렸다가 넣고, 그 안에 다시 재생하면 둘 다 넣지 않는다
 * - 방장 본인에게는 부르지 않는다(부르는 쪽이 거른다)
 */

export type PlaybackLine =
  | { line: 'paused' | 'resumed' | 'skipped-intro' | 'skipped-recap' }
  // 같은 `seekId`가 다시 오면 새 줄을 만들지 말고 그 줄의 시각을 바꾼다.
  | { line: 'seeked'; positionMs: number; seekId: number }
  | { line: 'episode-changed' }

/** 받은 전체 상태(`sync.state` payload · `GET …/sync`) 중 줄을 정하는 데 쓰는 칸. */
export interface PlaybackState {
  episode: { cowatchEpisodeId: number }
  status: string
  positionMs: number
  changeVersion: number | null
  cause: string | null
  skip?: string | null
}

export interface PlaybackNotices {
  /** 기준만 바꾼다 — 줄 없음. */
  baseline(state: PlaybackState): void
  /** 방송 하나. 바로 넣을 줄은 `onLine`으로 곧장, 멈춤 줄은 1초가 지나면 `onLine`으로. */
  broadcast(state: PlaybackState): void
  /** 기다리던 줄을 버리고 이동 줄 묶기를 끝내고 기준을 지운다 — 연결 끊김·방 종료·내가 방장이 됨·화면 닫힘. */
  reset(): void
}

export const SEEK_MERGE_MS = 2_000
export const PAUSE_HOLD_MS = 1_000

const SKIPS: Record<string, PlaybackLine> = {
  intro: { line: 'skipped-intro' },
  recap: { line: 'skipped-recap' },
}

export function createPlaybackNotices(
  onLine: (line: PlaybackLine) => void,
): PlaybackNotices {
  let base: PlaybackState | null = null
  /** 이동 줄 묶기 — 마지막 이동 뒤 2초 동안 열려 있다. */
  let seekWindow: { id: number; timer: ReturnType<typeof setTimeout> } | null =
    null
  let seekSeq = 0
  let pauseTimer: ReturnType<typeof setTimeout> | null = null

  function endSeekWindow() {
    if (seekWindow !== null) clearTimeout(seekWindow.timer)
    seekWindow = null
  }

  function clearPause() {
    if (pauseTimer !== null) clearTimeout(pauseTimer)
    pauseTimer = null
  }

  function seeked(positionMs: number) {
    const seekId = seekWindow?.id ?? ++seekSeq
    endSeekWindow()
    seekWindow = {
      id: seekId,
      timer: setTimeout(() => {
        seekWindow = null
      }, SEEK_MERGE_MS),
    }
    onLine({ line: 'seeked', positionMs, seekId })
  }

  function holdPause() {
    if (pauseTimer !== null) return
    pauseTimer = setTimeout(() => {
      pauseTimer = null
      onLine({ line: 'paused' })
    }, PAUSE_HOLD_MS)
  }

  return {
    baseline(state) {
      base = state
    },

    broadcast(state) {
      const previous = base
      if (previous === null) {
        base = state
        return
      }
      const version = state.changeVersion
      if (
        version === null ||
        (previous.changeVersion !== null && version <= previous.changeVersion)
      ) {
        // 바뀜 없는 방송(주기 tick 등) — 같은 버전이면 기준만 새 값으로.
        if (version === previous.changeVersion) base = state
        return
      }
      base = state

      if (
        state.episode.cowatchEpisodeId !== previous.episode.cowatchEpisodeId
      ) {
        endSeekWindow()
        clearPause()
        onLine({ line: 'episode-changed' })
        return
      }

      // 멈춤·다시 재생은 `cause` 대신 상태가 바뀐 것으로 본다 — 250ms 묶음에서 이동과 겹치면 `cause`가 `seek`이 된다.
      if (previous.status === 'PAUSED' && state.status === 'PLAYING') {
        if (pauseTimer !== null) clearPause()
        else onLine({ line: 'resumed' })
      } else if (
        state.status === 'PAUSED' &&
        previous.status !== 'PAUSED' &&
        previous.status !== 'PREPARING'
      ) {
        holdPause()
      }

      if (state.cause !== 'seek') return
      const skip = state.skip ? SKIPS[state.skip] : undefined
      if (skip) {
        endSeekWindow()
        onLine(skip)
      } else {
        seeked(state.positionMs)
      }
    },

    reset() {
      endSeekWindow()
      clearPause()
      base = null
    },
  }
}

/**
 * 이동 줄의 시각 글자(SPEC-FDH-376 §3). ko는 `h시간 m분 s초`에서 0인 단위를 빼고(0초 지점은 `0초`), 그 밖의
 * 언어는 `m:ss`, 1시간 이상이면 `h:mm:ss`.
 */
export function playbackTimeText(positionMs: number, language: string): string {
  const total = Math.max(0, Math.floor(positionMs / 1000))
  const h = Math.floor(total / 3600)
  const m = Math.floor((total % 3600) / 60)
  const s = total % 60
  if (language.startsWith('ko')) {
    const parts = [
      h > 0 ? `${h}시간` : '',
      m > 0 ? `${m}분` : '',
      s > 0 ? `${s}초` : '',
    ].filter(Boolean)
    return parts.length > 0 ? parts.join(' ') : '0초'
  }
  const ss = String(s).padStart(2, '0')
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`
}
