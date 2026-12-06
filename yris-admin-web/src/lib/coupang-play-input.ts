/**
 * 쿠팡플레이 입력 읽기 (cowatch-extension#66 계약서 §2·§5.4).
 *
 * 화면이 확장·서버를 부르기 **전에** 읽는다 — 못 읽는 입력은 요청 없이 끝난다. ID는 소문자 UUID다.
 * 대문자로 붙여 넣은 UUID는 소문자로 바꿔 읽는다(쿠팡플레이 주소는 소문자다).
 *
 * - 작품: UUID 한 줄, 또는 `coupangplay.com`·`www.coupangplay.com` 주소의 `titleId=` 쿼리
 *   (`/titles?titleId=<UUID>`). 재생 주소의 `parentId=`는 작품 ID라 그것도 받는다
 * - 회차: UUID 한 줄, 또는 재생 주소 `/play/<UUID>`(뒤 `/episode`·쿼리는 보지 않는다)
 * - 영화(계약서 §14): UUID 한 줄, 영화 작품 주소(`/titles?titleId=<UUID>`), 재생 주소
 *   (`/play/<UUID>/movie`·`/episode`). 영화는 재생 ID가 곧 작품 ID다
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const PLAY_PATH =
  /^\/play\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})(\/|$)/
const HOSTS = ['coupangplay.com', 'www.coupangplay.com']

function uuidOf(value: string | null): string | null {
  if (value === null) return null
  const lower = value.trim().toLowerCase()
  return UUID.test(lower) ? lower : null
}

/** 쿠팡플레이 주소. 못 읽거나 다른 사이트면 null. */
function coupangPlayUrl(value: string): URL | null {
  let url: URL
  try {
    // 스킴 없이 붙여 넣은 주소(`coupangplay.com/titles?…`)도 읽는다.
    url = new URL(value.includes('://') ? value : `https://${value}`)
  } catch {
    return null
  }
  return HOSTS.includes(url.hostname.toLowerCase()) ? url : null
}

/** 쿠팡플레이 작품 ID. 못 읽으면 null. 재생 주소의 회차 ID는 작품이 아니라 받지 않는다. */
export function parseCoupangPlayTitleInput(raw: string): string | null {
  const value = raw.trim()
  const direct = uuidOf(value)
  if (direct !== null) return direct
  const url = coupangPlayUrl(value)
  if (url === null) return null
  if (url.pathname.replace(/\/$/, '') === '/titles') {
    return uuidOf(url.searchParams.get('titleId'))
  }
  if (PLAY_PATH.test(url.pathname.toLowerCase())) {
    return uuidOf(url.searchParams.get('parentId'))
  }
  return null
}

/** 쿠팡플레이 회차 ID. 못 읽으면 null. 작품 주소(`/titles?…`)는 회차가 아니라 막는다. */
export function parseCoupangPlayEpisodeInput(raw: string): string | null {
  const value = raw.trim()
  const direct = uuidOf(value)
  if (direct !== null) return direct
  const url = coupangPlayUrl(value)
  if (url === null) return null
  return PLAY_PATH.exec(url.pathname.toLowerCase())?.[1] ?? null
}

/**
 * 쿠팡플레이 영화 ID(계약서 §14). 못 읽으면 null. 영화는 재생 ID = 작품 ID라 작품 주소의 `titleId`와
 * 재생 주소의 UUID를 모두 받는다. 영화인지는 확장이 쿠팡플레이에서 확인한다.
 */
export function parseCoupangPlayMovieInput(raw: string): string | null {
  const value = raw.trim()
  const direct = uuidOf(value)
  if (direct !== null) return direct
  const url = coupangPlayUrl(value)
  if (url === null) return null
  if (url.pathname.replace(/\/$/, '') === '/titles') {
    return uuidOf(url.searchParams.get('titleId'))
  }
  return PLAY_PATH.exec(url.pathname.toLowerCase())?.[1] ?? null
}

export type CoupangPlayInputTarget = 'title' | 'episode' | 'movie'

const INPUT_ERROR_TEXT: Record<CoupangPlayInputTarget, string> = {
  title: '쿠팡플레이 작품 ID를 읽지 못했습니다',
  episode: '쿠팡플레이 회차 ID를 읽지 못했습니다',
  movie: '쿠팡플레이 영화 ID를 읽지 못했습니다',
}

/** 화면이 못 읽은 쿠팡플레이 입력 — 확장·서버를 부르지 않은 실패다. 문구는 `messages.ts`가 가진다. */
export class CoupangPlayInputError extends Error {
  readonly target: CoupangPlayInputTarget

  constructor(target: CoupangPlayInputTarget) {
    super(INPUT_ERROR_TEXT[target])
    this.name = 'CoupangPlayInputError'
    this.target = target
  }
}

/** 읽은 작품 ID. 못 읽으면 {@link CoupangPlayInputError}를 던진다. */
export function requireCoupangPlayTitleId(raw: string): string {
  const id = parseCoupangPlayTitleInput(raw)
  if (id === null) throw new CoupangPlayInputError('title')
  return id
}

/**
 * 읽은 회차 ID(영화 작품이면 영화 ID). 못 읽으면 {@link CoupangPlayInputError}를 던진다. TV 작품은 회차
 * 입력만(작품 주소는 막음), 영화 작품은 영화 입력(작품 주소·재생 주소 모두)을 받는다(계약서 §14).
 */
export function requireCoupangPlayVideoId(
  raw: string,
  kind: 'episode' | 'movie' = 'episode',
): string {
  const id =
    kind === 'movie'
      ? parseCoupangPlayMovieInput(raw)
      : parseCoupangPlayEpisodeInput(raw)
  if (id === null) throw new CoupangPlayInputError(kind)
  return id
}
