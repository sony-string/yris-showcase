import { describe, expect, it } from 'vitest'
import {
  createEnabledSwitch,
  ENABLED_KEY,
  isEnabledValue,
  OFF_BADGE_COLOR,
} from './enabled'

/** 켜짐 여부·배지 (SPEC-FDH-230-ext §3.5·§5.4, 케이스 36·37). */

type Listener = (
  changes: Record<string, { newValue?: unknown }>,
  areaName: string,
) => void

function fakeChrome(initial: Record<string, unknown> = {}) {
  const stored = { ...initial }
  const listeners: Listener[] = []
  const badge = { text: '', color: null as string | null }
  const enabledSwitch = createEnabledSwitch({
    storage: {
      get: (key) =>
        Promise.resolve(key in stored ? { [key]: stored[key] } : {}),
      set: (items) => {
        Object.assign(stored, items)
        for (const listener of listeners) {
          listener(
            Object.fromEntries(
              Object.entries(items).map(([key, value]) => [
                key,
                { newValue: value },
              ]),
            ),
            'local',
          )
        }
        return Promise.resolve()
      },
    },
    onChanged: { addListener: (callback) => listeners.push(callback) },
    badge: {
      setBadgeText: ({ text }) => {
        badge.text = text
        return Promise.resolve()
      },
      setBadgeBackgroundColor: ({ color }) => {
        badge.color = color
        return Promise.resolve()
      },
    },
  })
  const emit: Listener = (changes, areaName) => {
    for (const listener of listeners) listener(changes, areaName)
  }
  return { enabledSwitch, stored, badge, emit }
}

describe('켜짐 여부', () => {
  it('케이스 36 — 저장소에 값이 없으면(처음 설치) 켜짐, false만 꺼짐', async () => {
    expect(await fakeChrome().enabledSwitch.isEnabled()).toBe(true)
    expect(
      await fakeChrome({ [ENABLED_KEY]: false }).enabledSwitch.isEnabled(),
    ).toBe(false)
    expect(isEnabledValue(undefined)).toBe(true)
    expect(isEnabledValue('false')).toBe(true)
    expect(isEnabledValue(false)).toBe(false)
  })

  it('저장소를 읽지 못하면 처음 설치와 같이 켜짐으로 본다', async () => {
    const enabledSwitch = createEnabledSwitch({
      storage: {
        get: () => Promise.reject(new Error('storage broken')),
        set: () => Promise.resolve(),
      },
      onChanged: { addListener: () => undefined },
      badge: {
        setBadgeText: () => Promise.resolve(),
        setBadgeBackgroundColor: () => Promise.resolve(),
      },
    })
    expect(await enabledSwitch.isEnabled()).toBe(true)
  })

  it('케이스 37 — 끄면 저장소 false·OFF 배지, 켜면 저장소 true·빈 배지', async () => {
    const { enabledSwitch, stored, badge } = fakeChrome()

    await enabledSwitch.setEnabled(false)
    expect(stored).toStrictEqual({ [ENABLED_KEY]: false })
    expect(badge).toStrictEqual({ text: 'OFF', color: OFF_BADGE_COLOR })

    await enabledSwitch.setEnabled(true)
    expect(stored).toStrictEqual({ [ENABLED_KEY]: true })
    expect(badge.text).toBe('')
  })

  it('케이스 37 — syncBadge는 저장된 값으로 배지를 맞춘다', async () => {
    const { enabledSwitch, badge } = fakeChrome({ [ENABLED_KEY]: false })

    await enabledSwitch.syncBadge()

    expect(badge.text).toBe('OFF')
  })

  it('다른 곳이 바꾼 값을 onChange로 받고, 다른 키·다른 저장소 변경은 무시한다', () => {
    const { enabledSwitch, emit } = fakeChrome()
    const seen: boolean[] = []
    enabledSwitch.onChange((enabled) => seen.push(enabled))

    emit({ [ENABLED_KEY]: { newValue: false } }, 'local')
    emit({ other: { newValue: 1 } }, 'local')
    emit({ [ENABLED_KEY]: { newValue: true } }, 'sync')
    emit({ [ENABLED_KEY]: {} }, 'local')

    expect(seen).toStrictEqual([false, true])
  })
})
