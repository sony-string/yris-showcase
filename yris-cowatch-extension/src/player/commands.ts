import type { PlayerTime } from '@/player/platform'
import type { PanelToTabMessage } from '@/schemas/player-messages'

/**
 * 패널 명령을 적용한다(SPEC-FDH-234-ext-player §2 「명령」 · LD-8 · SPEC-FDH-409-extension §2.2). 재생·멈춤은
 * 표준 `<video>`의 `play()`·`pause()`로 한다. 위치 이동은 OTT부(`PlayerPlatform.seek`)가 한다 — 넷플릭스는
 * [비공개] 플랫폼 내부 구현(FDH-280, 공개 저장소에서 제외), TVING은
 * `<video>` `currentTime`(LD-6, 로그인 실측). 회차 열기는 탭 메시지가 아니다(LD-11).
 *
 * 이동 목표는 OTT부 길이(③ `readTime`)로 자른다 — 넷플릭스 `<video>`의 `duration`은 회차 초반에
 * 본편보다 짧게 시작해 늘어나는 값이다. 광고 중 이동은 넷플릭스가 무시하므로 마지막 하나만
 * 보류했다가 광고가 끝나는 순간 한 번 적용한다(FDH-280 · 실측 R280-67). TVING은 늘 광고 아님이라
 * 보류하지 않는다(LD-16).
 */

export type PlayerCommand = Extract<
  PanelToTabMessage,
  { type: 'player/play' | 'player/pause' | 'player/seek' }
>

function play(video: HTMLVideoElement): void {
  const warn = (error: unknown) =>
    console.warn('[yris] 플레이어: 재생이 거절됐다', error)
  try {
    // 자동 재생 정책 등으로 거절되면 예외를 삼킨다 — 상태는 다음 보고가 알린다.
    void Promise.resolve(video.play()).catch(warn)
  } catch (error) {
    warn(error)
  }
}

export interface CommandRunnerDeps {
  /** 본편 위치·길이(OTT부 ③). 넷플릭스는 [비공개], TVING은 `<video>` 값. */
  readTime: (video: HTMLVideoElement | null) => PlayerTime | null
  /** 지금 광고 중인가(OTT부 ⑤). */
  isAd: () => boolean
  /**
   * 이동(OTT부 ④). 실패하면 그 명령을 버리고 경고만 남긴다 — 상태는 다음 보고가 알리고, 다시 맞출지는
   * 패널(FDH-233 sync-engine)이 정한다.
   */
  seek: (video: HTMLVideoElement, positionMs: number) => void
}

export interface CommandRunner {
  /** 찾음일 때 명령 하나를 적용한다. 광고 중 이동은 보류한다. */
  apply(video: HTMLVideoElement, command: PlayerCommand): void
  /** 찾음인 틱마다(그 영상). 광고가 막 끝났으면(광고 → 아님) 보류한 이동을 한 번 적용한다. */
  checkAdEnd(video: HTMLVideoElement): void
  /** 보류한 이동을 버린다 — 쉼·찾음이 아닌 틱·멈춤. */
  reset(): void
}

export function createCommandRunner(deps: CommandRunnerDeps): CommandRunner {
  /** 광고 중에 온 마지막 이동 목표. */
  let heldSeekMs: number | null = null
  /** 마지막으로 본 광고 여부 — 광고가 끝나는 순간을 잡는다. */
  let adSeen = false

  function seekWithinDuration(
    video: HTMLVideoElement,
    positionMs: number,
  ): void {
    const time = deps.readTime(video)
    if (!time) {
      console.warn(
        '[yris] 플레이어: 플레이어 길이를 몰라 이동을 버린다',
        positionMs,
      )
      return
    }
    deps.seek(video, Math.min(positionMs, time.durationMs))
  }

  return {
    apply(video, command) {
      switch (command.type) {
        case 'player/play':
          play(video)
          return
        case 'player/pause':
          video.pause()
          return
        case 'player/seek':
          if (deps.isAd()) {
            adSeen = true
            heldSeekMs = command.positionMs
            return
          }
          // 광고 밖에서 온 이동이 더 새롭다 — 아직 적용하지 않은 보류는 버린다.
          heldSeekMs = null
          seekWithinDuration(video, command.positionMs)
          return
      }
    },
    checkAdEnd(video) {
      const ad = deps.isAd()
      const held = heldSeekMs
      if (adSeen && !ad && held !== null) {
        heldSeekMs = null
        seekWithinDuration(video, held)
      }
      adSeen = ad
    },
    reset() {
      heldSeekMs = null
      adSeen = false
    },
  }
}
