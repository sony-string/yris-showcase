import type { Provider } from '@/lib/ott/providers'

/**
 * 플레이어 어댑터 경계(SPEC-FDH-409-extension §3.3 · ARCH-FDH-409 LD-6).
 *
 * 찾기·유예·주기·이벤트·통로·명령의 공통 규칙(SPEC-FDH-234-ext-player)은 `startPlayerAdapter`가 맡고,
 * OTT마다 다른 것은 이 경계 열 가지뿐이다. ①~⑦·⑩은 탭 스크립트 안에서 이 객체가, ⑧ 되돌림·열기
 * 주소와 ⑨ 탭 주소 판정은 탭 밖에서도 쓰므로 OTT 목록(`lib/ott/providers.ts`)이 맡는다.
 */

export interface PlayerTime {
  positionMs: number
  durationMs: number
}

export type SkipKind = 'intro' | 'recap'

/** 입력 하나의 분류(⑥). 막기·알리기 판정은 공통부(`input-guard.ts`)가 한다. */
export interface InputClass {
  /** 잠금 중 통과. */
  lockPass: boolean
  /** 회차 입력(막음). */
  episode: boolean
  /** 「다음 화」 누름 한 번. */
  nextPress: boolean
  skip: SkipKind | null
}

/** 틱 훅·탭 쪽 되돌림(⑦). 넷플릭스 `episode-guard` 모양 그대로. */
export interface EpisodeHooks {
  observe(videoId: string | null, found: boolean): void
  checkCountdown(): void
  reset(): void
}

/**
 * 페이지 구간(⑩) — 초 `[시작, 끝]`(SPEC-FDH-409-extension §3.10 · SD-36). 0 이상 정수이고 끝 > 시작일 때만
 * 값, 아니면 그 구간 `null`.
 */
export interface PageSegments {
  openingSec: [number, number] | null
  recapSec: [number, number] | null
}

export interface PlayerPlatform {
  provider: Provider
  /** ① 재생 화면 경로 → 회차 코드. 재생 화면이 아니면 `null`. */
  watchVideoId(pathname: string): string | null
  /** ② 영상 요소. */
  findVideo(doc: Document): HTMLVideoElement | null
  /** ③ 본편 위치·길이. 받지 못했으면 `null`(찾는 중). */
  readTime(video: HTMLVideoElement | null): PlayerTime | null
  /** ④ 이동. 목표는 공통부가 ③ 길이로 자른 값이다. */
  seek(video: HTMLVideoElement, positionMs: number): void
  /** ⑤ 광고 중인가. */
  isAd(doc: Document): boolean
  /** ⑥ 입력 분류. */
  classifyInput(event: Event): InputClass
  /** ⑦ 틱 훅·탭 쪽 되돌림. 없으면 `null`. */
  createEpisodeHooks(doc: Document, isOn: () => boolean): EpisodeHooks | null
  /**
   * ⑩ 페이지 구간. 페이지 데이터의 회차 코드가 `videoId`와 같을 때만 값, 아니면 `null`(넷플릭스는 늘
   * `null`). 공통부가 찾음이 되거나 찾음인 채 회차 코드가 바뀔 때 한 번 부른다. 던지지 않는다.
   */
  pageSegments(doc: Document, videoId: string): PageSegments | null
  /** 시계 띄우기. 돌려준 함수로 멈춘다. */
  start(win: Window, now: () => number): () => void
}
