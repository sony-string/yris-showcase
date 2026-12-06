import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { readAccount } from '@/lib/account'
import { env } from '@/lib/env'
import { noTrackHeaders } from '@/lib/no-track'
import { getVisitorId, isCoreVisitorCookie } from '@/lib/visitor-id'
import { accountSchema } from '@/schemas/account'
import type { GetTokenResponse } from '@/schemas/messages'

/**
 * 방문자 번호 쿠키 발급 보충(서비스 워커 전용).
 *
 * 확장만 쓰고 웹에서 쿠키를 받지 못했으면(지웠거나 오래돼 사라짐) core-api `/v1` 요청을 한 번 보내
 * `yris_vid`를 받게 한다. core-api는 필터 단계에서 쿠키를 심으므로 응답 상태와 무관하다. 패널은 탭마다
 * 따로 떠서 각자 발급하면 서로 다른 번호를 심는 경합이 생기므로 이 일은 서비스 워커 한 곳에서만 한다.
 *
 * - 브라우저 세션에 한 번만 보낸다(`storage.session`의 `visitor.ensureTried`). 쿠키가 지워지면 표식도 지운다
 * - 응답의 `X-Yris-Visitor-Id` 값은 저장하지 않는다. 정본은 쿠키 하나다
 */

export const ENSURE_TRIED_KEY = 'visitor.ensureTried'
/** 발급 요청 제한 — 넘으면 취소하고 경고만 남긴다. */
export const VISITOR_ENSURE_TIMEOUT_MS = 10_000

/** 확장이 이미 부르는 core-api 경로라 새 계약이 없다. */
function ensureUrl(): string {
  return `${env.coreApiBaseUrl}/v1/users/me/reading-history`
}

async function alreadyTried(): Promise<boolean> {
  const stored = await browser.storage.session.get(ENSURE_TRIED_KEY)
  return stored[ENSURE_TRIED_KEY] === true
}

function stateOf(value: unknown): string | null {
  const parsed = accountSchema.safeParse(value)
  return parsed.success ? parsed.data.state : null
}

async function sendEnsureRequest(accessToken: string): Promise<void> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), VISITOR_ENSURE_TIMEOUT_MS)
  try {
    const response = await fetch(ensureUrl(), {
      headers: {
        Authorization: `Bearer ${accessToken}`,
        ...noTrackHeaders(),
      },
      credentials: 'include',
      cache: 'no-store',
      signal: controller.signal,
    })
    await response.text()
    if (!response.ok) {
      console.warn(`[yris] 방문자 번호 쿠키 발급 요청 응답 ${response.status}`)
    }
  } finally {
    clearTimeout(timer)
  }
}

/**
 * 발급 보충을 띄운다 — 시작할 때 한 번, 계정이 로그인으로 바뀔 때 본다. 돌려준 함수로 걷는다.
 *
 * `getToken`은 백그라운드 토큰 관리의 것을 받는다(관리를 둘 만들면 재발급이 겹친다).
 */
export function startVisitorCookieKeeper(
  getToken: () => Promise<GetTokenResponse>,
): () => void {
  let inFlight: Promise<void> | null = null
  let stopped = false

  async function ensure(): Promise<void> {
    if (stopped) return
    const account = await readAccount()
    if (account?.state !== 'signed-in') return
    if (await alreadyTried()) return
    if ((await getVisitorId()) !== null) return
    // 실패해도 이번 세션에는 다시 보내지 않는다 — 보내기 전에 표식을 먼저 쓴다.
    await browser.storage.session.set({ [ENSURE_TRIED_KEY]: true })
    const token = await getToken()
    if (!('accessToken' in token)) {
      console.warn(
        `[yris] 방문자 번호 쿠키 발급 요청을 보내지 못했습니다: 토큰 없음(${token.state})`,
      )
      return
    }
    // 받는 사이 회원 쿠키가 거절돼 비회원 토큰을 받았으면 보내지 않는다 — core는 비회원 토큰을 모른다.
    // 표식을 걷어 다음 로그인 계기에 다시 받게 한다.
    if ((await readAccount())?.state !== 'signed-in') {
      await browser.storage.session.remove(ENSURE_TRIED_KEY)
      return
    }
    await sendEnsureRequest(token.accessToken)
  }

  /** 진행 중이면 새로 만들지 않고 함께 기다린다. 밖으로 예외를 던지지 않는다. */
  function trigger(): Promise<void> {
    inFlight ??= ensure()
      .catch((error: unknown) => {
        const name = error instanceof Error ? error.name : 'unknown'
        console.warn(`[yris] 방문자 번호 쿠키 발급 요청 실패: ${name}`)
      })
      .finally(() => {
        inFlight = null
      })
    return inFlight
  }

  const handleStorageChanged = (
    changes: Record<string, Browser.storage.StorageChange>,
    areaName: string,
  ) => {
    const change = changes.account
    if (areaName !== 'session' || !change) return
    if (
      stateOf(change.newValue) === 'signed-in' &&
      stateOf(change.oldValue) !== 'signed-in'
    ) {
      void trigger()
    }
  }

  const handleCookieChanged = (info: Browser.cookies.CookieChangeInfo) => {
    if (!info.removed || info.cause === 'overwrite') return
    if (!isCoreVisitorCookie(info.cookie)) return
    // 쿠키가 사라졌으면 다음 로그인 계기에 다시 받을 수 있게 한다.
    void browser.storage.session.remove(ENSURE_TRIED_KEY)
  }

  browser.storage.onChanged.addListener(handleStorageChanged)
  browser.cookies.onChanged.addListener(handleCookieChanged)
  void trigger()

  return () => {
    stopped = true
    browser.storage.onChanged.removeListener(handleStorageChanged)
    browser.cookies.onChanged.removeListener(handleCookieChanged)
  }
}
