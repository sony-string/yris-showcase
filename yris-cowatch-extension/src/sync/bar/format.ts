import type { Language } from '@/lib/i18n'

/**
 * 싱크 바의 시각·차이·초 문구(SPEC-FDH-233-sync-bar §3.5). 언어를 인자로 받는 순수 함수다.
 * 문구 묶음(texts.md)의 보간 값으로 들어가므로 단위 글자(초·분·s·m)도 여기서 붙인다.
 */

const SECOND = 1000

/** 초 내림. 1시간 미만 `m:ss`, 이상 `h:mm:ss`. */
export function clock(ms: number): string {
  const totalSeconds = Math.max(0, Math.floor(ms / SECOND))
  const hours = Math.floor(totalSeconds / 3600)
  const minutes = Math.floor((totalSeconds % 3600) / 60)
  const seconds = totalSeconds % 60
  const ss = String(seconds).padStart(2, '0')
  if (hours === 0) return `${minutes}:${ss}`
  return `${hours}:${String(minutes).padStart(2, '0')}:${ss}`
}

/** 받침이 있어 「으로」를 붙이는 끝 숫자(영·삼·육). 나머지는 「로」. */
const EURO_DIGITS = new Set(['0', '3', '6'])

/** 이동 목적지. ko는 시각 뒤에 「으로」·「로」를 붙이고 en은 시각 그대로다. */
export function target(ms: number, language: Language): string {
  const time = clock(ms)
  if (language !== 'ko') return time
  return EURO_DIGITS.has(time.slice(-1)) ? `${time}으로` : `${time}로`
}

/** 방 기준과의 차이(부호 무시). 초는 올림, 분·시간은 내림. */
export function gap(diffMs: number, language: Language): string {
  const seconds = Math.ceil(Math.abs(diffMs) / SECOND)
  const ko = language === 'ko'
  if (seconds < 60) return ko ? `${seconds}초` : `${seconds}s`
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) return ko ? `${minutes}분` : `${minutes}m`
  const hours = Math.floor(minutes / 60)
  return ko ? `${hours}시간` : `${hours}h`
}

/** 방장 연결 끊김 카운트다운 초. 올림이고 1 아래는 1이다(§2 「참가자 안내」, SD-31). */
export function countdown(ms: number): number {
  return Math.max(1, Math.ceil(ms / SECOND))
}

export interface EpisodeRef {
  season: number | null
  episode: number | null
}

/** 윗줄 회차 문구의 키와 보간 값. 키 앞 `cowatch.sync.`은 뺐다. */
export function episodeLabel(e: EpisodeRef): {
  key: string
  values: Record<string, string>
} {
  if (e.episode === null) return { key: 'top.episodeUnknown', values: {} }
  if (e.season === null) {
    return { key: 'top.episodeOnly', values: { episode: String(e.episode) } }
  }
  return {
    key: 'top.episode',
    values: { season: String(e.season), episode: String(e.episode) },
  }
}
