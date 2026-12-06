/**
 * 회차 띠(`EpisodeStrip`)의 치수 — 프레임·손잡이의 px 좌표를 한 곳에서 계산한다.
 *
 * 띠는 프레임 수만큼 가로로 길어서 화면 폭과 상관없이 px로 놓고, 바깥 뷰포트가 가로로 스크롤한다.
 * 좌표는 인라인 `style`에 px 숫자로만 넣는다(퍼센트 `calc()`는 jsdom 계산 스타일을 깨뜨린다).
 */

export interface EpisodeStripGeometry {
  /** 프레임 한 칸 너비(px). 그림 상자는 16:9다. */
  frame: number
  /** 프레임 사이 틈(px) — 손잡이 선이 이 틈을 지난다. */
  gap: number
  /** 띠 양끝 여백(px). */
  pad: number
  /** 프레임 위 띠(손잡이 배지)의 높이(px). */
  lane: number
}

/** 띠 치수 — 한 칸 176px(16:9 그림 + 회차 번호·제목 한 줄). */
export const EPISODE_STRIP_GEOMETRY: EpisodeStripGeometry = {
  frame: 176,
  gap: 8,
  pad: 16,
  lane: 40,
}

function pitch(geometry: EpisodeStripGeometry): number {
  return geometry.frame + geometry.gap
}

/** 그림 상자 높이(px, 16:9). */
export function frameBoxHeight(geometry: EpisodeStripGeometry): number {
  return (geometry.frame * 9) / 16
}

/** 손잡이 자리 — 그 회차 프레임 바로 뒤 틈의 가운데. 「여기까지 봤어요」 지점이다. */
export function handleLeft(
  geometry: EpisodeStripGeometry,
  episode: number,
): number {
  return geometry.pad + episode * pitch(geometry) - geometry.gap / 2
}

/** 띠 전체 너비(px). */
export function trackWidth(
  geometry: EpisodeStripGeometry,
  max: number,
): number {
  return geometry.pad * 2 + max * pitch(geometry) - geometry.gap
}

export function clampEpisode(episode: number, max: number): number {
  return Math.min(Math.max(Math.round(episode), 1), max)
}

/** 띠 위 x(px)에 가장 가까운 손잡이 자리의 회차 — 끌기·누르기를 회차로 바꾼다. */
export function episodeAtX(
  geometry: EpisodeStripGeometry,
  x: number,
  max: number,
): number {
  return clampEpisode(
    (x - geometry.pad + geometry.gap / 2) / pitch(geometry),
    max,
  )
}
