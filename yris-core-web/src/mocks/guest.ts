import { MOCK_REQUESTER } from '@/mocks/cowatch-catalog'

/**
 * 목 core-api의 같이보기 비회원 — 비회원 쿠키(`yris_grt`)와 비회원 토큰을 흉내 낸다.
 *
 * 목은 HttpOnly 쿠키를 볼 수 없어 이 모듈의 값(`mockGuestCookie`)이 브라우저 쿠키 자리다. 첫 요청은 쿠키가
 * 없어 「만 14세 이상이에요」 확인을 요구하고(400), 확인과 함께 오면 비회원을 만들어 쿠키를 「내려 준」 것으로
 * 둔다. 그 뒤로는 본문 없이도 같은 비회원으로 준다.
 *
 * 비회원 토큰은 서명 없는 JWT 모양이다 — 웹 채팅 화면의 계정 신호가 본문의 `sub`를 읽고, 목 cowatch
 * 핸들러는 `kind`로 비회원을 가린다(회원 전용 403·비회원 닉네임).
 */

export interface MockGuest {
  userId: string
  nickname: string
  nicknameCode: string
}

/** 목 비회원 — 무작위 닉네임 대신 고정값이라 화면에 나온 이름을 단언할 수 있다. */
export const MOCK_GUEST: MockGuest = {
  userId: '01900000-0000-7000-8000-00000000a001',
  nickname: '말랑한 고양이',
  nicknameCode: '420117',
}

/** 비회원 토큰 수명 — 회원과 같은 10분. */
const GUEST_TOKEN_TTL_SECONDS = 600

let mockGuestCookie: MockGuest | null = null

export function resetMockGuestCookie(): void {
  mockGuestCookie = null
}

/** 테스트가 「이 브라우저에 이미 비회원 쿠키가 있다」를 세운다. */
export function setMockGuestCookie(isSet: boolean): void {
  mockGuestCookie = isSet ? MOCK_GUEST : null
}

export function mockGuestCookieValue(): MockGuest | null {
  return mockGuestCookie
}

/** 확인과 함께 온 첫 요청 — 비회원을 만들어 쿠키를 내려 준다. 이미 있으면 같은 비회원이다. */
export function issueMockGuestCookie(): MockGuest {
  mockGuestCookie ??= MOCK_GUEST
  return mockGuestCookie
}

function encodeSegment(value: object): string {
  return btoa(
    String.fromCharCode(...new TextEncoder().encode(JSON.stringify(value))),
  )
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '')
}

function decodeSegment(segment: string): unknown {
  const base64 = segment.replace(/-/g, '+').replace(/_/g, '/')
  const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=')
  const bytes = Uint8Array.from(atob(padded), (char) => char.charCodeAt(0))
  return JSON.parse(new TextDecoder().decode(bytes))
}

/** 비회원 토큰 — 계약의 클레임(`sub`·`iat`·`exp`·`kind`·`nickname`·`nicknameCode`)만 싣는다. */
export function mockGuestAccessToken(guest: MockGuest): string {
  const iat = Math.floor(Date.now() / 1000)
  return [
    encodeSegment({ alg: 'HS256', typ: 'JWT' }),
    encodeSegment({
      sub: guest.userId,
      iat,
      exp: iat + GUEST_TOKEN_TTL_SECONDS,
      kind: 'GUEST',
      nickname: guest.nickname,
      nicknameCode: guest.nicknameCode,
    }),
    'mock',
  ].join('.')
}

/** 요청의 Bearer가 비회원 토큰이면 그 비회원 — 회원 토큰·토큰 없음은 null. */
export function mockGuestOf(request: Request): MockGuest | null {
  const token = request.headers
    .get('Authorization')
    ?.match(/^Bearer (.+)$/)?.[1]
  const payload = token?.split('.')[1]
  if (payload === undefined) return null
  try {
    const claims = decodeSegment(payload) as Record<string, unknown>
    if (claims.kind !== 'GUEST') return null
    return {
      userId: String(claims.sub),
      nickname: String(claims.nickname),
      nicknameCode: String(claims.nicknameCode),
    }
  } catch {
    return null
  }
}

/** 목 cowatch가 보는 요청자 — 비회원 토큰이면 그 비회원, 아니면 목 회원 요청자(U3). */
export function mockRequesterOf(request: Request): MockGuest {
  return mockGuestOf(request) ?? MOCK_REQUESTER
}
