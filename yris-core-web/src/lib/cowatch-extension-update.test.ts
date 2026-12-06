import { describe, expect, it } from 'vitest'
import { requestUpdate, storeUrl } from '@/lib/cowatch-extension-update'
import {
  installTestExtension,
  sentOfType,
  setUserAgentData,
} from '@/test/fake-extension'

/** vite.config.ts가 테스트 빌드에 넣는 고정 확장 ID. */
const TEST_EXTENSION_ID = 'abcdefghijklmnopabcdefghijklmnop'

describe('requestUpdate', () => {
  it.each([['update_available'], ['no_update'], ['throttled']] as const)(
    '확장이 %s로 답하면 그 값을 돌려준다',
    async (status) => {
      setUserAgentData()
      installTestExtension(undefined, {
        kind: 'reply',
        response: { status, extra: 1 },
      })

      await expect(requestUpdate()).resolves.toBe(status)
      expect(sentOfType('request-update')).toStrictEqual([
        {
          extensionId: TEST_EXTENSION_ID,
          message: { type: 'request-update' },
        },
      ])
    },
  )

  // #54
  it('콜백에 오류가 실리면 닿지 않은 것으로 본다', async () => {
    installTestExtension(undefined, { kind: 'lastError' })

    await expect(requestUpdate()).resolves.toBe('unreachable')
  })

  // #54
  it('모르는 status면 닿지 않은 것으로 본다', async () => {
    installTestExtension(undefined, {
      kind: 'reply',
      response: { status: 'x' },
    })

    await expect(requestUpdate()).resolves.toBe('unreachable')
  })

  it('런타임이 없으면 보내지 않고 닿지 않은 것으로 본다', async () => {
    await expect(requestUpdate()).resolves.toBe('unreachable')
    expect(sentOfType('request-update')).toHaveLength(0)
  })

  it('보내기가 던지면 닿지 않은 것으로 본다', async () => {
    ;(window as unknown as { chrome: unknown }).chrome = {
      runtime: {
        sendMessage: () => {
          throw new Error('막힘')
        },
      },
    }

    await expect(requestUpdate()).resolves.toBe('unreachable')
  })
})

describe('storeUrl', () => {
  // #22
  it('크롬 웹 스토어의 확장 상세 주소를 확장 ID로 조립한다', () => {
    expect(storeUrl()).toBe(
      `https://chromewebstore.google.com/detail/${TEST_EXTENSION_ID}`,
    )
  })
})
