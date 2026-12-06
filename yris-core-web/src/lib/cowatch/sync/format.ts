/**
 * 싱크 바의 시각·회차 문구(SPEC-FDH-233-sync-bar §3.5). 확장 `src/sync/bar/format.ts`에서 웹 채팅 화면의
 * 재생 카드가 쓰는 `clock()`·`episodeLabel()`만 복사했다(SPEC-FDH-344-chat-web §3.1).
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
