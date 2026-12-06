/**
 * TVING 직접 넣기 입력 읽기 (SPEC-FDH-409-admin §3.11 `lib/tving-input.ts`).
 *
 * 화면이 확장·서버를 부르기 **전에** 읽는다 — 못 읽는 입력은 요청 없이 「회차 코드를 넣어 주세요」(영화는
 * 「영화 코드를 넣어 주세요」)로 끝난다. 앞뒤 공백은 뺀다. 주소는 `tving.com`·`www.tving.com`·`m.tving.com`의
 * 재생 주소이고 스킴 없이 붙여 넣어도 읽는다.
 *
 * - TV 작품(`episode`): 회차 코드 `E` + 9자리나 `/player/E…`. 작품 코드(`P…`)·작품 주소(`/contents/P…`)·
 *   영화 코드(`M…`)는 막는다.
 * - 영화 작품(`movie`, SD-40): 영화 코드 `M` + 숫자 1~9자리(옛 영화 `M38433`), `/player/M…`, 또는
 *   `/contents/M…`(영화는 콘텐츠 페이지가 곧 작품 하나다). 회차 코드(`E…`)·작품 코드(`P…`)는 막는다.
 */

export type TvingInputKind = 'episode' | 'movie'

const CODE: Record<TvingInputKind, RegExp> = {
  episode: /^E\d{9}$/,
  movie: /^M\d{1,9}$/,
}
/** 주소 경로 — TV는 재생 주소만, 영화는 재생 주소와 콘텐츠 주소(작품 = 영화 하나). */
const URL_PATH: Record<TvingInputKind, RegExp> = {
  episode: /^\/player\/(E\d{9})\/?$/,
  movie: /^\/(?:player|contents)\/(M\d{1,9})\/?$/,
}
const HOSTS = ['tving.com', 'www.tving.com', 'm.tving.com']

/** TVING 회차 코드(영화 작품이면 영화 코드). 못 읽으면 null. */
export function parseTvingInput(
  raw: string,
  kind: TvingInputKind = 'episode',
): string | null {
  const value = raw.trim()
  if (CODE[kind].test(value)) return value
  let url: URL
  try {
    // 스킴 없이 붙여 넣은 주소(`tving.com/player/…`)도 읽는다.
    url = new URL(value.includes('://') ? value : `https://${value}`)
  } catch {
    return null
  }
  if (!HOSTS.includes(url.hostname.toLowerCase())) return null
  return URL_PATH[kind].exec(url.pathname)?.[1] ?? null
}

/** 화면이 못 읽은 TVING 입력 — 확장·서버를 부르지 않은 실패다. 문구는 `messages.ts`가 가진다. */
export class TvingInputError extends Error {
  /** 무엇을 기다렸나 — 영화 작품이면 영화 코드. */
  readonly kind: TvingInputKind

  constructor(kind: TvingInputKind = 'episode') {
    super(
      kind === 'movie'
        ? 'TVING 영화 코드를 읽지 못했습니다'
        : 'TVING 회차 코드를 읽지 못했습니다',
    )
    this.name = 'TvingInputError'
    this.kind = kind
  }
}

/** 읽은 회차 코드(영화 작품이면 영화 코드). 못 읽으면 {@link TvingInputError}를 던진다. */
export function requireTvingVideoId(
  raw: string,
  kind: TvingInputKind = 'episode',
): string {
  const videoId = parseTvingInput(raw, kind)
  if (videoId === null) throw new TvingInputError(kind)
  return videoId
}
