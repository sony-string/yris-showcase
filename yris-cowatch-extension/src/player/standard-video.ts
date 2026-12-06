import type { PlayerTime } from '@/player/platform'

/**
 * 표준 `<video>`로 읽고 옮기는 OTT(TVING·쿠팡플레이)의 시각·이동(SPEC-FDH-409-extension §3.4 표 1 ·
 * cowatch-extension#66 계약 §8). 두 OTT 모두 `currentTime` 이동이 된다(로그인 실측 — TVING 착지 오차
 * ≤ 0.004초, 쿠팡플레이 3~5ms·멈춘 채 이동 됨).
 */

/** 위치·길이. 길이가 유한한 양수가 아니면 `null`(찾는 중). */
export function readStandardVideoTime(
  video: HTMLVideoElement | null,
): PlayerTime | null {
  if (!video) return null
  const { currentTime, duration } = video
  if (!Number.isFinite(duration) || duration <= 0) return null
  if (!Number.isFinite(currentTime) || currentTime < 0) return null
  const durationMs = Math.round(duration * 1000)
  return {
    positionMs: Math.min(Math.round(currentTime * 1000), durationMs),
    durationMs,
  }
}

/** `<video>` 재생 위치를 옮긴다 — 목표는 공통부가 길이로 자른 값이다. */
export function seekStandardVideo(
  video: HTMLVideoElement,
  positionMs: number,
): void {
  video.currentTime = positionMs / 1000
}
