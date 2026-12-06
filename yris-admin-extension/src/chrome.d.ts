/**
 * 확장이 쓰는 `chrome` API의 최소 타입 — `@types/chrome`을 들이지 않는다(SPEC-FDH-230-ext §6).
 * 이 전역은 입구(`background.ts`)와 팝업 입구(`popup/popup.ts`)만 쓴다. 수집·해석·탐색과 켜짐 여부
 * 모듈(`enabled.ts`)은 `chrome` 없이 node에서도 돈다.
 */
declare namespace chrome.runtime {
  interface ExtensionEvent<Callback> {
    addListener(callback: Callback): void
    removeListener(callback: Callback): void
  }

  interface MessageSender {
    /** 연결을 연 페이지의 출처(크롬 80+). */
    readonly origin?: string
    readonly url?: string
  }

  interface Port {
    readonly name: string
    readonly sender?: MessageSender
    postMessage(message: unknown): void
    disconnect(): void
    readonly onMessage: ExtensionEvent<(message: unknown, port: Port) => void>
    readonly onDisconnect: ExtensionEvent<(port: Port) => void>
  }

  interface PlatformInfo {
    readonly os: string
    readonly arch: string
  }

  /** `externally_connectable`에 적은 웹 페이지가 `chrome.runtime.connect(id)`로 연 포트. */
  const onConnectExternal: ExtensionEvent<(port: Port) => void>

  /** 브라우저 프로필이 시작될 때 — 꺼짐 배지를 다시 붙인다. */
  const onStartup: ExtensionEvent<() => void>

  /** 설치·업데이트·다시 로드 때. */
  const onInstalled: ExtensionEvent<() => void>

  function getPlatformInfo(): Promise<PlatformInfo>
}

declare namespace chrome.storage {
  interface StorageChange {
    readonly oldValue?: unknown
    readonly newValue?: unknown
  }

  interface StorageArea {
    get(keys: string): Promise<Record<string, unknown>>
    set(items: Record<string, unknown>): Promise<void>
  }

  /** 켜짐 여부 하나만 둔다(SD-29). */
  const local: StorageArea

  const onChanged: chrome.runtime.ExtensionEvent<
    (changes: Record<string, StorageChange>, areaName: string) => void
  >
}

declare namespace chrome.action {
  function setBadgeText(details: { text: string }): Promise<void>
  function setBadgeBackgroundColor(details: { color: string }): Promise<void>
}
