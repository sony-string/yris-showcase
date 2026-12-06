import { browser } from 'wxt/browser'
import { env } from '@/lib/env'

/** 웹 같이보기 목록 주소(SPEC-FDH-234-ext-handoff §3.3). */
export function webLobbyUrl(): string {
  return `${env.webBaseUrl}/cowatch`
}

/**
 * 같이보기 목록을 새 탭으로 연다. 열린 YRIS 탭을 찾지 않고 패널은 그대로 둔다(LD-5 — 권한을
 * 늘리지 않는다).
 */
export function openWebLobby(): void {
  void Promise.resolve(browser.tabs.create({ url: webLobbyUrl() })).catch(
    () => {},
  )
}

/** 웹 방 페이지 주소 — 방 모달이 열린다. */
export function webRoomUrl(roomId: string): string {
  return `${webLobbyUrl()}/rooms/${encodeURIComponent(roomId)}`
}

/**
 * 웹 방 페이지에서 로그인 창을 여는 주소 — 웹이 그 방 모달 위에 로그인 창을 띄우고, 로그인하면 `login`을
 * 걷는다. 로그인한 뒤 「참여하기」 한 번으로 웹 → 확장 넘김을 타 같은 넷플릭스 탭에 이어진다.
 */
export function webRoomLoginUrl(roomId: string): string {
  return `${webRoomUrl(roomId)}?login=1`
}

/**
 * 비회원 안내의 「로그인」으로 연 웹 탭 — 로그인한 뒤 대기 화면의 「YRIS 탭으로 가기」가 그 탭으로 돌아간다.
 * 패널 메모리에만 둔다(대기 화면도 같은 패널 문서다).
 */
let loginTab: { roomId: string; tabId: number } | null = null

/** 비회원 안내의 「로그인」 — 보던 방의 웹 페이지를 로그인 창과 함께 새 탭으로 열고 그 탭을 기억한다. */
export function openWebRoomLogin(roomId: string): void {
  void Promise.resolve(browser.tabs.create({ url: webRoomLoginUrl(roomId) }))
    .then((tab) => {
      if (tab?.id !== undefined) loginTab = { roomId, tabId: tab.id }
    })
    .catch(() => {})
}

/**
 * 대기 화면의 「YRIS 탭으로 가기」 — 「로그인」으로 열었던 그 방의 웹 탭으로 옮긴다. 그 탭이 닫혔거나 기억이
 * 없으면 그 방 페이지(로그인 창 없이)를 새 탭으로 연다.
 */
export async function goToWebRoomTab(roomId: string): Promise<void> {
  if (loginTab?.roomId === roomId) {
    try {
      const tab = await browser.tabs.update(loginTab.tabId, { active: true })
      if (tab?.windowId !== undefined) {
        await browser.windows.update(tab.windowId, { focused: true })
      }
      return
    } catch {
      // 탭이 닫혔다 — 새 탭으로 연다.
      loginTab = null
    }
  }
  await Promise.resolve(browser.tabs.create({ url: webRoomUrl(roomId) })).catch(
    () => {},
  )
}

/**
 * 「로그인」으로 연 웹 탭에서 그 방을 다시 넘겨받아 패널이 방에 들어갔다 — 다 쓴 그 탭을 닫고 넷플릭스 탭
 * (`netflixTabId`, 패널이 붙은 탭)을 앞에 둔다. 확장이 연 탭(기억한 번호)이 같은 방의 넘김을 보냈을 때만
 * 닫는다 — 확장이 열지 않은 탭은 닫지 않는다. 사용자가 이미 닫았으면 아무 일도 하지 않는다.
 */
export async function closeLoginTabAfterRejoin(
  roomId: string,
  fromTabId: number | undefined,
  netflixTabId: number | null,
): Promise<void> {
  if (loginTab?.roomId !== roomId || loginTab.tabId !== fromTabId) return
  const { tabId } = loginTab
  loginTab = null
  try {
    await browser.tabs.remove(tabId)
  } catch {
    return
  }
  if (netflixTabId === null) return
  await Promise.resolve(
    browser.tabs.update(netflixTabId, { active: true }),
  ).catch(() => {})
}

/** 시험용 — 기억한 로그인 탭을 잊는다. */
export function resetWebLoginTabForTest(): void {
  loginTab = null
}
