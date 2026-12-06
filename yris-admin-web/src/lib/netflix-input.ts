import { NETFLIX_ID_MAX } from '@/schemas/netflix-extension'

/**
 * 넷플릭스 주소·ID 읽기 (SPEC-FDH-230-web §3.1 `lib/netflix-input.ts`).
 *
 * 화면이 확장·서버를 부르기 **전에** 읽는다 — 못 읽는 입력은 요청 없이 형식 문구로 끝난다(web §2).
 * 규칙은 넷플릭스 수집이 서버에 있던 때의 입력 읽기를 그대로 옮겼다: 앞뒤 공백을 빼고, 5자리 이상
 * 숫자이거나 `netflix.com`(하위 도메인 포함) 주소의 `title/`·`watch/`·`jbv=` 뒤 5자리 이상 숫자.
 * 넷플릭스 GraphQL이 int32만 받으므로(`NETFLIX_ID_MAX`) 그보다 크면 못 읽은 것으로 본다.
 */

const DIGITS = /^\d{5,}$/
const PATH_ID = /(?:title|watch)\/(\d{5,})/
const JBV_ID = /[?&]jbv=(\d{5,})/

function toNetflixId(digits: string): number | null {
  const value = Number(digits)
  return Number.isSafeInteger(value) && value >= 1 && value <= NETFLIX_ID_MAX
    ? value
    : null
}

/** 넷플릭스 작품·회차 ID. 못 읽으면 null. */
export function parseNetflixInput(raw: string): number | null {
  const value = raw.trim()
  if (DIGITS.test(value)) return toNetflixId(value)
  let url: URL
  try {
    // 스킴 없이 붙여 넣은 주소(`netflix.com/title/…`)도 읽는다.
    url = new URL(value.includes('://') ? value : `https://${value}`)
  } catch {
    return null
  }
  const host = url.hostname.toLowerCase()
  if (host !== 'netflix.com' && !host.endsWith('.netflix.com')) return null
  const path = PATH_ID.exec(url.pathname)
  if (path) return toNetflixId(path[1])
  const jbv = JBV_ID.exec(url.search === '' ? '?' : url.search)
  return jbv ? toNetflixId(jbv[1]) : null
}

/** 화면이 못 읽은 넷플릭스 입력 — 확장·서버를 부르지 않은 실패다. 문구는 `messages.ts`가 가진다. */
export class NetflixInputError extends Error {
  constructor() {
    super('넷플릭스 입력을 읽지 못했습니다')
    this.name = 'NetflixInputError'
  }
}

/** 읽은 ID. 못 읽으면 {@link NetflixInputError}를 던진다 — 쓰기 훅이 같은 실패 경로로 문구를 보인다. */
export function requireNetflixId(raw: string): number {
  const id = parseNetflixInput(raw)
  if (id === null) throw new NetflixInputError()
  return id
}
