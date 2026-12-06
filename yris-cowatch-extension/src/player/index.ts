import { onPanelConnect } from '@/lib/tab-channel'
import { createChannelTable } from '@/player/channels'
import { createCommandRunner } from '@/player/commands'
import { installInputGuard } from '@/player/input-guard'
import type {
  EpisodeHooks,
  PlayerPlatform,
  PlayerTime,
} from '@/player/platform'
import { createVideoWatcher } from '@/player/video-watcher'
import {
  panelToTabMessageSchema,
  type PanelToTabMessage,
  type TabToPanelMessage,
} from '@/schemas/player-messages'

/**
 * 플레이어 어댑터(SPEC-FDH-234-ext-player · ARCH §3 ext-player · §5.6 · SPEC-FDH-409-extension §2.2 · §3.3).
 * OTT 탭 스크립트 입구(`entrypoints/netflix.content.ts`·`tving.content.ts`·`coupang-play.content.ts`)가 그 OTT부(`PlayerPlatform`)를
 * 넘겨 부른다. 확장 격리 공간에서 돈다. 찾기·유예·주기·이벤트·통로·명령은 OTT와 무관한 공통부이고,
 * OTT마다 다른 것은 경계 열 가지뿐이다(`player/platform.ts`).
 *
 * 넷플릭스의 위치 이동·본편 시각 읽기는 [비공개] 플랫폼 내부 구현이라 공개 저장소에서 제외했습니다
 * (FDH-280). TVING은 표준 `<video>`로 읽고 옮긴다(LD-6).
 *
 * 어댑터는 읽고 따르기만 한다 — 무엇을 언제 할지는 패널(FDH-233 sync-engine). 예외는 늘 같은
 * 규칙인 넷플릭스 회차 바꾸기 막기(SD-21). TVING은 회차 입력을 막지 않는다(LD-7).
 *
 * 상태(§5.1): 쉼 → {찾는 중 | 못 찾음} ↔ 찾음. 떼지 않은 통로가 0이면 쉼 — 타이머·보고·잠금·
 * 회차 막기가 모두 꺼진다. 캡처 리스너는 걸린 채 표가 비어 통과시킨다.
 */

export interface PlayerAdapterDeps {
  now?: () => number
  doc?: Document
  win?: Window
  /**
   * 본편 시각 읽기 대역. 기본은 OTT부 `readTime`(넷플릭스는 [비공개] 시계 —
   * 어댑터가 `platform.start`로 띄운다). 시험이 대역을 넣으면 시계를 띄우지 않는다.
   */
  readTime?: (video: HTMLVideoElement | null) => PlayerTime | null
}

const LOST: TabToPanelMessage = { type: 'player/lost' }

/** 틱 훅이 없는 OTT(TVING·쿠팡플레이) — 탭 쪽 되돌림·카운트다운 누르기가 없다. */
const NO_EPISODE_HOOKS: EpisodeHooks = {
  observe() {},
  checkCountdown() {},
  reset() {},
}

/** 어댑터를 띄운다. 돌려준 함수로 멈춘다(통로를 닫고 리스너·타이머를 뗀다). */
export function startPlayerAdapter(
  platform: PlayerPlatform,
  deps: PlayerAdapterDeps = {},
): () => void {
  const doc = deps.doc ?? document
  const win = deps.win ?? window
  const now = deps.now ?? (() => Date.now())
  const stopClock = deps.readTime ? () => {} : platform.start(win, now)
  const readTime = deps.readTime ?? platform.readTime
  let stopped = false

  const commands = createCommandRunner({
    readTime,
    isAd: () => platform.isAd(doc),
    seek: platform.seek,
  })

  const table = createChannelTable({
    onWake: () => watcher.start(),
    onIdle() {
      watcher.stop()
      episodeGuard.reset()
      commands.reset()
    },
    onJoin(channel) {
      // 마지막 틱 기준으로 답하지 않고 지금 다시 판정한다 — 틱 사이에 길이가 비면 찾는 중이라
      // `durationMs` 0인 state를 보내지 않는다. 판정이 바뀌어 모두에게 보냈으면 새 통로도 받았다.
      if (watcher.refresh()) return
      // 이미 판정이 난 상태면 새 통로에만 답한다. 찾는 중이면 판정이 날 때 모두에게 간다.
      const state = watcher.currentState()
      if (state) table.send(channel, state)
      else if (watcher.phase() === 'lost') table.send(channel, LOST)
    },
    onCommand(channel, command) {
      // 적용 전에 다시 판정한다 — 틱 사이에 길이가 비면 찾는 중이라 버린다(이동이 0초로 가지 않게).
      const announced = watcher.refresh()
      const video = watcher.foundVideo()
      if (video) {
        commands.apply(video, command)
        return
      }
      // 못 찾음이면 그 통로에 다시 알린다(방금 모두에게 보냈으면 그것으로 갈음). 찾는 중이면
      // 플레이어가 뜨는 중이라 답하지 않는다.
      if (watcher.phase() === 'lost' && !announced) table.send(channel, LOST)
    },
  })

  const episodeGuard =
    platform.createEpisodeHooks(doc, table.isAwake) ?? NO_EPISODE_HOOKS

  const watcher = createVideoWatcher({
    doc,
    win,
    now,
    platform,
    readTime,
    onState: (state) => table.broadcast(state),
    onLost: () => table.broadcast(LOST),
    onObserve: (watchVideoId, found) =>
      episodeGuard.observe(watchVideoId, found),
    onTick() {
      episodeGuard.checkCountdown()
      // 광고 중 보류한 이동은 찾음인 채 광고가 끝날 때만 적용한다 — 그 사이 못 찾음이면 버린다.
      const video = watcher.foundVideo()
      if (video) commands.checkAdEnd(video)
      else commands.reset()
    },
  })

  const removeInputGuard = installInputGuard(win, {
    classify: platform.classifyInput,
    isEpisodeBlockOn: table.isAwake,
    isLockOn: () => table.isLockOn() && watcher.phase() === 'found',
    onBlocked: (input) => table.broadcast({ type: 'player/blocked', input }),
    onNextPressed: () => table.broadcast({ type: 'player/next-pressed' }),
    onSkipPressed: (kind) =>
      table.broadcast({ type: 'player/skip-pressed', kind }),
  })

  onPanelConnect<PanelToTabMessage, TabToPanelMessage>(
    panelToTabMessageSchema,
    (channel) => {
      // 골격 `onPanelConnect`는 떼는 함수를 주지 않는다 — 멈춘 뒤 붙는 통로는 바로 닫는다.
      if (stopped) {
        channel.close()
        return
      }
      table.accept(channel)
    },
  )

  return () => {
    if (stopped) return
    stopped = true
    removeInputGuard()
    watcher.stop()
    episodeGuard.reset()
    commands.reset()
    stopClock()
    table.closeAll()
  }
}
