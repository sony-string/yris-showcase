/**
 * 어드민 확장 켜짐 여부 (SPEC-FDH-230-ext §3.5·§5.4, SD-29).
 *
 * 저장소(`chrome.storage.local`)에 키 하나만 둔다. 값이 없으면(처음 설치) 켜진 것으로 본다. 꺼져 있는
 * 동안 툴바 아이콘에 「OFF」 배지를 단다. `chrome` 전역을 쓰지 않는다 — 입구와 팝업이 실물을 넘기고
 * 테스트는 가짜를 넘긴다.
 */

/** 저장소 키. */
export const ENABLED_KEY = 'enabled'

/** 꺼짐 배지. */
export const OFF_BADGE_TEXT = 'OFF'
export const OFF_BADGE_COLOR = '#6b7280'

/** `chrome.storage.local` 중 쓰는 것. */
export interface EnabledStorage {
  get(keys: string): Promise<Record<string, unknown>>
  set(items: Record<string, unknown>): Promise<void>
}

/** `chrome.storage.onChanged` 중 쓰는 것. */
export interface EnabledChangeEvent {
  addListener(
    callback: (
      changes: Record<string, { readonly newValue?: unknown }>,
      areaName: string,
    ) => void,
  ): void
}

/** `chrome.action` 중 쓰는 것. */
export interface BadgeApi {
  setBadgeText(details: { text: string }): Promise<void>
  setBadgeBackgroundColor(details: { color: string }): Promise<void>
}

/** 저장된 값 → 켜짐 여부. `false`만 꺼짐이고, 없음·다른 값은 켜짐이다. */
export function isEnabledValue(value: unknown): boolean {
  return value !== false
}

/** 켜짐 여부에 맞춰 배지를 붙이거나 지운다. */
export async function syncBadge(
  badge: BadgeApi,
  enabled: boolean,
): Promise<void> {
  if (enabled) {
    await badge.setBadgeText({ text: '' })
    return
  }
  await badge.setBadgeBackgroundColor({ color: OFF_BADGE_COLOR })
  await badge.setBadgeText({ text: OFF_BADGE_TEXT })
}

export interface EnabledSwitch {
  /** 지금 켜져 있는가. 저장소를 못 읽으면 처음 설치와 같이 켜짐으로 본다. */
  isEnabled(): Promise<boolean>
  /** 켜거나 끄고 배지를 바로 맞춘다. */
  setEnabled(enabled: boolean): Promise<void>
  /** 다른 곳(팝업·서비스 워커)이 바꾼 값을 받는다. */
  onChange(listener: (enabled: boolean) => void): void
  /** 저장된 값으로 배지를 맞춘다 — 서비스 워커가 깨어날 때. */
  syncBadge(): Promise<void>
}

export function createEnabledSwitch(deps: {
  storage: EnabledStorage
  onChanged: EnabledChangeEvent
  badge: BadgeApi
}): EnabledSwitch {
  const { storage, onChanged, badge } = deps

  async function isEnabled(): Promise<boolean> {
    try {
      const items = await storage.get(ENABLED_KEY)
      return isEnabledValue(items[ENABLED_KEY])
    } catch {
      return true
    }
  }

  return {
    isEnabled,
    async setEnabled(enabled) {
      await storage.set({ [ENABLED_KEY]: enabled })
      await syncBadge(badge, enabled)
    },
    onChange(listener) {
      onChanged.addListener((changes, areaName) => {
        const change = changes[ENABLED_KEY]
        if (areaName !== 'local' || change === undefined) {
          return
        }
        listener(isEnabledValue(change.newValue))
      })
    },
    async syncBadge() {
      await syncBadge(badge, await isEnabled())
    },
  }
}
