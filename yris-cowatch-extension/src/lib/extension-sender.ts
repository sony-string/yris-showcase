import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'

/**
 * 보낸 쪽이 이 확장의 페이지(패널 등)인가. 탭 스크립트는 `sender.url`이 그 웹 페이지 주소라
 * 걸러진다(LD-1 — 넷플릭스 탭 스크립트는 토큰을 받지 않는다).
 */
export function isExtensionPage(
  sender: Browser.runtime.MessageSender | undefined,
): boolean {
  if (!sender || sender.id !== browser.runtime.id || !sender.url) return false
  try {
    const extensionOrigin = new URL(browser.runtime.getURL('/')).origin
    return new URL(sender.url).origin === extensionOrigin
  } catch {
    return false
  }
}
