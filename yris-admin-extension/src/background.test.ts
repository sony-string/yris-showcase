import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { z } from 'zod'
import { FakePort } from './test/fake-port'

/**
 * 서비스 워커 입구 — 실물 `chrome`·`console`·Zod 설정에 무엇을 꽂는지(SPEC-FDH-230-ext §5·§6, 케이스
 * 28·35·37).
 *
 * 입구는 최상위에서 리스너를 거는 모듈이라 테스트마다 모듈을 새로 읽고, `chrome`과 빌드 값
 * `__YRIS_ALLOWED_ORIGINS__`는 전역으로 꽂는다.
 */

const ADMIN = 'https://admin.example.com'

type StorageListener = (
  changes: Record<string, { newValue?: unknown }>,
  areaName: string,
) => void

let onConnect: ((port: FakePort) => void) | null = null
let storageListeners: StorageListener[] = []
let startupListeners: (() => void)[] = []
let stored: Record<string, unknown> = {}
let badge: { text: string; color: string | null }

/** 팝업이 저장소를 바꾼 것처럼 — 값을 쓰고 변경 이벤트를 넘긴다. */
function storeEnabled(value: boolean) {
  stored.enabled = value
  for (const listener of storageListeners) {
    listener({ enabled: { newValue: value } }, 'local')
  }
}

beforeEach(() => {
  vi.resetModules()
  onConnect = null
  storageListeners = []
  startupListeners = []
  stored = {}
  badge = { text: '', color: null }
  // Zod 전역 설정은 모듈을 새로 읽어도 남는다 — 입구가 켜는지 보려면 꺼 두고 시작한다.
  z.config({ jitless: false })
  vi.stubGlobal('__YRIS_ALLOWED_ORIGINS__', [ADMIN])
  vi.stubGlobal('chrome', {
    runtime: {
      onConnectExternal: {
        addListener: (callback: (port: FakePort) => void) => {
          onConnect = callback
        },
      },
      onStartup: {
        addListener: (callback: () => void) => startupListeners.push(callback),
      },
      onInstalled: { addListener: () => undefined },
      getPlatformInfo: () => Promise.resolve({ os: 'mac', arch: 'arm' }),
    },
    storage: {
      local: {
        get: (key: string) =>
          Promise.resolve(key in stored ? { [key]: stored[key] } : {}),
        set: (items: Record<string, unknown>) => {
          Object.assign(stored, items)
          return Promise.resolve()
        },
      },
      onChanged: {
        addListener: (callback: StorageListener) =>
          storageListeners.push(callback),
      },
    },
    action: {
      setBadgeText: ({ text }: { text: string }) => {
        badge.text = text
        return Promise.resolve()
      },
      setBadgeBackgroundColor: ({ color }: { color: string }) => {
        badge.color = color
        return Promise.resolve()
      },
    },
  })
})

afterEach(() => {
  vi.doUnmock('@/schemas/netflix-extension')
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  z.config({ jitless: false })
})

async function loadBackground() {
  await import('./background')
  if (onConnect === null) {
    throw new Error('입구가 onConnectExternal에 리스너를 걸지 않았다')
  }
  return onConnect
}

describe('서비스 워커 입구', () => {
  // [비공개] 넷플릭스 가짜 응답(fixture)으로 수집을 돌리는 케이스는 공개 저장소에서 제외했습니다.

  it('Zod eval 확인(new Function)이 MV3 CSP 위반으로 남지 않게 규약 스키마보다 먼저 jitless를 켠다', async () => {
    let jitlessWhenSchemasBuilt: boolean | undefined
    vi.doMock('@/schemas/netflix-extension', async (importOriginal) => {
      // Zod 4는 첫 객체 스키마를 만들 때 eval 허용을 묻는다 — 그 순간의 설정을 적는다.
      jitlessWhenSchemasBuilt = z.config().jitless
      return importOriginal()
    })

    await loadBackground()

    expect(jitlessWhenSchemasBuilt).toBe(true)
  })
})

describe('켜기·끄기 배선', () => {
  it('케이스 37 — 저장소가 false로 바뀌면 OFF 배지, true로 바뀌면 빈 배지', async () => {
    await loadBackground()

    storeEnabled(false)
    await vi.waitFor(() => expect(badge.text).toBe('OFF'))
    expect(badge.color).toBe('#6b7280')

    storeEnabled(true)
    await vi.waitFor(() => expect(badge.text).toBe(''))
  })

  it('케이스 37 — 꺼진 채 브라우저가 시작되면(onStartup) OFF 배지를 다시 붙인다', async () => {
    stored.enabled = false
    await loadBackground()
    badge.text = ''

    for (const listener of startupListeners) listener()

    await vi.waitFor(() => expect(badge.text).toBe('OFF'))
  })

  // [비공개] 넷플릭스 가짜 응답(fixture)으로 수집을 돌리는 케이스는 공개 저장소에서 제외했습니다.
})
