/**
 * 로그인 뒤 돌아갈 자리.
 *
 * OAuth 성공 착지는 언제나 메인이다. 같이보기처럼 **로그인이 필요해서 잠깐 나갔다 오는** 경로는 그
 * 사실을 기억해 뒀다가 돌아와야 하는데, 서버가 착지 주소를 바꾸는 것은 인증 계약을 흔드는 일이라
 * 복귀는 화면 쪽이 진다.
 *
 * 저장소가 `sessionStorage`인 것은 왕복이 **같은 탭의 이동**이기 때문이다. 탭을 닫으면 사라지고 다른
 * 탭으로는 새지 않는다. 기록에는 경로만 담는다.
 */

export const LOGIN_RETURN_STORAGE_KEY = 'yris.loginReturn'

/**
 * 기록의 수명. 로그인을 중간에 그만두면 기록이 남는데, 한참 뒤의 로그인까지 끌려가면 사용자가
 * 의도한 이동이 아니게 되므로 상한을 둔다.
 */
const TTL_MS = 10 * 60 * 1000

interface StoredReturn {
  v: 1
  to: string
  savedAt: number
}

/** 앱 내부 경로인가 — `//`로 시작하는 프로토콜 상대 주소는 외부다. */
function isInternalPath(to: unknown): to is string {
  return typeof to === 'string' && to.startsWith('/') && !to.startsWith('//')
}

/** @param to 앱 안의 경로 + search. 외부 주소는 저장하지 않는다 */
export function saveLoginReturn(to: string): void {
  if (!isInternalPath(to)) return
  const record: StoredReturn = { v: 1, to, savedAt: Date.now() }
  try {
    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify(record),
    )
  } catch {
    // 저장이 막힌 환경(프라이빗 모드)에서는 복귀만 없다 — 로그인 자체는 그대로 진행된다.
  }
}

/**
 * 기록을 읽고 **지운다**. 읽기만 하고 남겨 두면 다음 로그인에도 같은 자리로 끌려간다.
 *
 * @return 돌아갈 경로. 형식이 틀렸거나 수명을 넘겼거나 외부 주소면 null
 */
export function consumeLoginReturn(): string | null {
  const to = peekLoginReturn()
  clearLoginReturn()
  return to
}

/** 기록을 지우지 않고 읽는다 — 곧 돌아갈 자리가 있는지만 볼 때. 반환은 {@link consumeLoginReturn}과 같다. */
export function peekLoginReturn(): string | null {
  let raw: string | null = null
  try {
    raw = window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)
  } catch {
    return null
  }
  if (raw === null) return null

  try {
    const parsed = JSON.parse(raw) as Partial<StoredReturn>
    if (parsed.v !== 1 || !isInternalPath(parsed.to)) return null
    if (typeof parsed.savedAt !== 'number') return null
    if (Date.now() - parsed.savedAt > TTL_MS) return null
    return parsed.to
  } catch {
    return null
  }
}

export function clearLoginReturn(): void {
  try {
    window.sessionStorage.removeItem(LOGIN_RETURN_STORAGE_KEY)
  } catch {
    // 위와 같음.
  }
}
