/** `newRequestId()`가 고르는 글자 62개(SPEC-FDH-234-ext-connection §3.2). */
const ALPHABET =
  'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789'

/** `send`가 받는 요청 ID 형식(계약 1-3 `x-request-id`). 어기면 부르는 쪽 결함이다. */
export const REQUEST_ID_PATTERN = /^[A-Za-z0-9_-]{8,36}$/

/**
 * 영숫자 8자 요청 ID — 바이트 8개를 받아 바이트마다 `값 % 62`번째 글자를 고른다(ARCH §5.8).
 * 싱크·채팅이 SEND의 `x-request-id`와 오류 짝 맞춤에 쓴다.
 */
export function newRequestId(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(8))
  return Array.from(bytes, (byte) => ALPHABET.charAt(byte % 62)).join('')
}
