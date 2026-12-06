import { describe, expect, it } from 'vitest'
import { detectDeviceKind } from '@/lib/device-kind'

const MAC_SAFARI =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15'
const MAC_CHROME =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36'

describe('deviceKind', () => {
  it('userAgentData.mobile=true · iPadOS UA(Macintosh + 터치 5) · 맥 크롬이면 mobile · mobile · pc', () => {
    expect(
      detectDeviceKind({
        userAgent: MAC_CHROME,
        maxTouchPoints: 0,
        userAgentData: { mobile: true },
      }),
    ).toBe('mobile')
    expect(detectDeviceKind({ userAgent: MAC_SAFARI, maxTouchPoints: 5 })).toBe(
      'mobile',
    )
    expect(
      detectDeviceKind({
        userAgent: MAC_CHROME,
        maxTouchPoints: 0,
        userAgentData: { mobile: false },
      }),
    ).toBe('pc')
  })

  it('판별 정보가 없는 안드로이드·아이폰 UA는 mobile이다', () => {
    expect(
      detectDeviceKind({
        userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)',
        maxTouchPoints: 5,
      }),
    ).toBe('mobile')
    expect(
      detectDeviceKind({
        userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel 8)',
        maxTouchPoints: 5,
      }),
    ).toBe('mobile')
  })
})
