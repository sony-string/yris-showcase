import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { env } from '@/lib/env'
import { noTrackHeaders } from '@/lib/no-track'
import {
  noticeSnackbarSchema,
  type NoticeSnackbar,
} from '@/schemas/notice-snackbar'
import {
  noticeVersion,
  useNoticeSnackbarStore,
} from '@/stores/notice-snackbar-store'

/**
 * 설문 공지 띠(core-web #237) — 조회·닫힘·열기. 화면은 `components/notice-snackbar/NoticeSnackbarBand.tsx`.
 *
 * - 조회: core-api 공개 조회 `GET /v1/notice-snackbar`(인증 없음, 웹과 같은 주소). 이미 host 권한이 있는 core 주소라
 *   권한이 늘지 않는다. 공개 응답이라 `apiFetch`를 쓰지 않는다 — `apiFetch`는 토큰을 싣고, 회원도 비회원도 아닌
 *   패널(P24 로그인 안내 등)에서는 요청 없이 던져 방 밖 화면에 공지를 띄울 수 없다. 주소(`env`)·쿠키 없이·
 *   기록 거부 표시는 `apiFetch`와 같고, 어드민이 끄거나 고친 값이 바로 보이게 캐시를 쓰지 않는다.
 * - 언제: 패널을 열 때 한 번(`usePanelStartup`)과 패널이 다시 보일 때(`visibilitychange`). 탭을 자주 오가도
 *   요청이 몰리지 않게 다시 보일 때는 앞 조회에서 1분이 지났을 때만 부른다.
 * - 200은 띠, 204는 없음. 실패(연결·5xx·계약 밖 본문)는 경고만 남기고 지금 값을 둔다 — 처음부터 실패하면 그리지
 *   않는다(웹의 조회 캐시와 같은 동작).
 * - 닫힘: 판(`<id>:<updatedAt>`)을 `chrome.storage.local`의 `yris.noticeSnackbarDismissed`에 둔다(패널 테마·언어와
 *   같은 저장소). 이 기기 확장에만 남는다 — 웹에서 닫은 것과는 따로다. 다른 탭의 패널에서 닫아도 따라 숨는다.
 */

export const NOTICE_DISMISSED_STORAGE_KEY = 'yris.noticeSnackbarDismissed'
/** 패널이 다시 보일 때 다시 부르는 최소 간격. */
export const NOTICE_REFRESH_INTERVAL_MS = 60_000
/** 조회 제한 — 넘으면 끊고 경고만 남긴다(다음 보일 때 다시 부른다). */
export const NOTICE_FETCH_TIMEOUT_MS = 10_000

/** 공지 조회. 켜짐이면 공지, 꺼짐(204)이면 `null`. 그 밖은 던진다. */
export async function fetchNoticeSnackbar(): Promise<NoticeSnackbar | null> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), NOTICE_FETCH_TIMEOUT_MS)
  try {
    const response = await fetch(`${env.coreApiBaseUrl}/v1/notice-snackbar`, {
      headers: noTrackHeaders(),
      credentials: 'omit',
      cache: 'no-store',
      signal: controller.signal,
    })
    if (response.status === 204) return null
    if (response.status !== 200) {
      throw new Error(`설문 공지 조회 응답 ${response.status}`)
    }
    return noticeSnackbarSchema.parse(await response.json())
  } finally {
    clearTimeout(timer)
  }
}

async function readDismissedVersion(): Promise<string | null> {
  const stored = await browser.storage.local.get(NOTICE_DISMISSED_STORAGE_KEY)
  const value: unknown = stored[NOTICE_DISMISSED_STORAGE_KEY]
  return typeof value === 'string' ? value : null
}

/**
 * 공지를 받아 두고 패널이 다시 보일 때·다른 패널이 닫을 때를 따라간다. 돌려준 함수로 걷는다.
 *
 * 닫은 판을 먼저 읽고 조회한다 — 이미 닫은 공지가 한 번 비쳤다 사라지지 않게.
 */
export function startNoticeSnackbar(): () => void {
  let stopped = false
  let inFlight = false
  // 처음 조회(닫은 판을 읽은 뒤)보다 먼저 보일 때 조회가 끼어들지 않게 지금부터 잰다.
  let lastStartedAt = Date.now()

  function refresh(): void {
    if (stopped || inFlight) return
    inFlight = true
    lastStartedAt = Date.now()
    fetchNoticeSnackbar()
      .then((notice) => {
        if (!stopped) useNoticeSnackbarStore.setState({ notice })
      })
      .catch((error: unknown) => {
        if (!stopped) console.warn('[yris] 설문 공지 조회 실패', error)
      })
      .finally(() => {
        inFlight = false
      })
  }

  function handleVisibility(): void {
    if (document.visibilityState === 'hidden') return
    if (Date.now() - lastStartedAt < NOTICE_REFRESH_INTERVAL_MS) return
    refresh()
  }

  function handleChanged(changes: {
    [key: string]: Browser.storage.StorageChange
  }): void {
    if (!(NOTICE_DISMISSED_STORAGE_KEY in changes)) return
    const next: unknown = changes[NOTICE_DISMISSED_STORAGE_KEY]?.newValue
    useNoticeSnackbarStore.setState({
      dismissedVersion: typeof next === 'string' ? next : null,
    })
  }

  document.addEventListener('visibilitychange', handleVisibility)
  browser.storage.local.onChanged.addListener(handleChanged)
  void readDismissedVersion()
    .then((version) => {
      if (!stopped)
        useNoticeSnackbarStore.setState({ dismissedVersion: version })
    })
    .catch(() => {})
    .finally(refresh)

  return () => {
    stopped = true
    document.removeEventListener('visibilitychange', handleVisibility)
    browser.storage.local.onChanged.removeListener(handleChanged)
  }
}

/** X — 이 판을 닫는다. 화면을 먼저 숨기고 저장한다(저장 실패는 이번 패널에서만 숨는다). */
export function dismissNoticeSnackbar(notice: NoticeSnackbar): void {
  const version = noticeVersion(notice)
  useNoticeSnackbarStore.setState({ dismissedVersion: version })
  void Promise.resolve(
    browser.storage.local.set({ [NOTICE_DISMISSED_STORAGE_KEY]: version }),
  ).catch(() => {})
}

/**
 * 공지를 누름 — 설문 주소를 새 탭으로 열고(패널의 다른 웹 이동과 같은 `tabs.create`, 권한 없이 된다) 그 판을
 * 닫는다. 패널과 OTT 탭은 그대로 둔다.
 */
export function openNoticeSnackbar(notice: NoticeSnackbar): void {
  void Promise.resolve(browser.tabs.create({ url: notice.url })).catch(() => {})
  dismissNoticeSnackbar(notice)
}
