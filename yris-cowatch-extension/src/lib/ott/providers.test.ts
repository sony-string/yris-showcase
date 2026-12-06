import { describe, expect, it } from 'vitest'
import {
  isVideoIdOf,
  isWatchUrl,
  parseProvider,
  providerOf,
  VIDEO_ID_PATTERN,
  watchUrlOf,
  watchVideoIdOf,
} from '@/lib/ott/providers'

/** OTT 목록(SPEC-FDH-409-extension §3.2 · §4 케이스 1~3·86). */

describe('providerOf', () => {
  it('https:이고 host가 표와 같을 때만 그 OTT, 나머지는 null — #1', () => {
    expect(providerOf('https://www.tving.com/player/E003278306')).toBe('TVING')
    expect(providerOf('https://www.netflix.com/watch/81234567')).toBe('NETFLIX')
    for (const url of [
      'https://tving.com/player/E003278306',
      'http://www.tving.com/player/E003278306',
      'https://m.tving.com/player/E003278306',
      'about:blank',
      undefined,
    ]) {
      expect(providerOf(url)).toBeNull()
    }
  })
})

describe('watchVideoIdOf', () => {
  it('TVING 재생 경로의 1번 묶음만 회차 코드다 — #2', () => {
    expect(watchVideoIdOf('TVING', '/player/E003278306')).toBe('E003278306')
    expect(watchVideoIdOf('TVING', '/player/E003278306/')).toBe('E003278306')
    for (const path of [
      '/player/E00327830',
      '/player/E0032783061',
      '/player/e003278306',
      '/contents/P001336142',
    ]) {
      expect(watchVideoIdOf('TVING', path)).toBeNull()
    }
  })

  it('넷플릭스 경로는 /watch/ 숫자 그대로, OTT마다 경로 식이 따로다', () => {
    expect(watchVideoIdOf('NETFLIX', '/watch/81234567')).toBe('81234567')
    expect(watchVideoIdOf('NETFLIX', '/player/E003278306')).toBeNull()
    expect(watchVideoIdOf('TVING', '/watch/81234567')).toBeNull()
  })
})

describe('watchUrlOf', () => {
  it('OTT·회차 코드로 재생 화면 주소를 만든다 — #3', () => {
    expect(watchUrlOf('TVING', 'E003278306')).toBe(
      'https://www.tving.com/player/E003278306',
    )
    expect(watchUrlOf('NETFLIX', '81234567')).toBe(
      'https://www.netflix.com/watch/81234567',
    )
  })
})

describe('그 밖의 판정', () => {
  it('parseProvider는 세 값만, isWatchUrl은 어느 OTT든 재생 화면이면 참, 코드 식은 OTT마다', () => {
    expect(parseProvider('TVING')).toBe('TVING')
    expect(parseProvider('NETFLIX')).toBe('NETFLIX')
    expect(parseProvider('WAVVE')).toBeNull()
    expect(parseProvider('tving')).toBeNull()
    expect(parseProvider(null)).toBeNull()

    expect(isWatchUrl('https://www.tving.com/player/E003278306')).toBe(true)
    expect(isWatchUrl('https://www.netflix.com/watch/81234567?t=1')).toBe(true)
    expect(isWatchUrl('https://www.tving.com/contents/P001336142')).toBe(false)
    expect(isWatchUrl('https://example.com/player/E003278306')).toBe(false)

    expect(isVideoIdOf('TVING', 'E003278306')).toBe(true)
    expect(isVideoIdOf('TVING', '81234567')).toBe(false)
    expect(isVideoIdOf('NETFLIX', 'E003278306')).toBe(false)
    expect(VIDEO_ID_PATTERN.test('E003278306')).toBe(true)
    expect(VIDEO_ID_PATTERN.test('81234567')).toBe(true)
    expect(VIDEO_ID_PATTERN.test('E00327830')).toBe(false)
  })
})

describe('TVING 영화 코드(SD-40)', () => {
  it('영화 재생 경로 /player/M+1~9자리도 재생 화면이고 코드는 1번 묶음, 꼴이 다르면 null — FDH-409 #86', () => {
    expect(watchVideoIdOf('TVING', '/player/M000369589')).toBe('M000369589')
    expect(watchVideoIdOf('TVING', '/player/M000369589/')).toBe('M000369589')
    expect(watchVideoIdOf('TVING', '/player/M38433')).toBe('M38433')
    expect(watchVideoIdOf('TVING', '/player/M1')).toBe('M1')
    for (const path of [
      '/player/M',
      '/player/M0003695890',
      '/player/E38433',
      '/player/m000369589',
      '/player/P001336142',
      '/contents/M000369589',
    ]) {
      expect(watchVideoIdOf('TVING', path)).toBeNull()
    }
    expect(watchVideoIdOf('NETFLIX', '/watch/M000369589')).toBeNull()

    expect(isWatchUrl('https://www.tving.com/player/M000369589')).toBe(true)
    expect(isWatchUrl('https://www.tving.com/player/M38433')).toBe(true)
    expect(isWatchUrl('https://www.tving.com/contents/M000369589')).toBe(false)
    expect(watchUrlOf('TVING', 'M000369589')).toBe(
      'https://www.tving.com/player/M000369589',
    )
  })

  it('코드 식 — TVING은 E+9자리·M+1~9자리, 넷플릭스는 숫자만, 두 식의 합도 M을 받는다 — FDH-409 #86 · #88', () => {
    expect(isVideoIdOf('TVING', 'M000369589')).toBe(true)
    expect(isVideoIdOf('TVING', 'M38433')).toBe(true)
    expect(isVideoIdOf('TVING', 'E003278306')).toBe(true)
    expect(isVideoIdOf('TVING', 'M')).toBe(false)
    expect(isVideoIdOf('TVING', 'M0003695890')).toBe(false)
    expect(isVideoIdOf('TVING', 'E38433')).toBe(false)
    expect(isVideoIdOf('TVING', 'P001336142')).toBe(false)
    expect(isVideoIdOf('NETFLIX', 'M000369589')).toBe(false)
    expect(VIDEO_ID_PATTERN.test('M000369589')).toBe(true)
    expect(VIDEO_ID_PATTERN.test('M38433')).toBe(true)
    expect(VIDEO_ID_PATTERN.test('M')).toBe(false)
    expect(VIDEO_ID_PATTERN.test('M0003695890')).toBe(false)
    expect(VIDEO_ID_PATTERN.test('P000000001')).toBe(false)
  })
})

/** 쿠팡플레이(cowatch-extension#66 계약 §2 — 주소·코드 식). */
describe('쿠팡플레이', () => {
  const EP = '21d1ec6a-7c50-402e-acda-8bf722bf65af'
  const TITLE = '84b84af0-277f-4e7f-b936-11c5825c005d'

  it('host는 www.coupangplay.com 하나 — 맨 도메인·http·다른 host는 null', () => {
    expect(providerOf(`https://www.coupangplay.com/play/${EP}/episode`)).toBe(
      'COUPANG_PLAY',
    )
    for (const url of [
      `https://coupangplay.com/play/${EP}/episode`,
      `http://www.coupangplay.com/play/${EP}/episode`,
      `https://m.coupangplay.com/play/${EP}/episode`,
    ]) {
      expect(providerOf(url)).toBeNull()
    }
  })

  it('재생 경로 /play/<UUID>(/…)의 UUID만 회차 코드다 — 쿼리·꼬리는 보지 않는다', () => {
    expect(watchVideoIdOf('COUPANG_PLAY', `/play/${EP}/episode`)).toBe(EP)
    expect(watchVideoIdOf('COUPANG_PLAY', `/play/${EP}`)).toBe(EP)
    expect(watchVideoIdOf('COUPANG_PLAY', `/play/${EP}/`)).toBe(EP)
    expect(
      isWatchUrl(
        `https://www.coupangplay.com/play/${EP}/episode?titleId=${EP}&type=EPISODE&parentId=${TITLE}`,
      ),
    ).toBe(true)
    for (const path of [
      `/play/${EP.toUpperCase()}/episode`,
      `/play/${EP.slice(0, -1)}/episode`,
      `/play/${EP}x/episode`,
      `/titles`,
      `/content/${TITLE}`,
      `/watch/81234567`,
    ]) {
      expect(watchVideoIdOf('COUPANG_PLAY', path)).toBeNull()
    }
    expect(
      isWatchUrl(`https://www.coupangplay.com/titles?titleId=${TITLE}`),
    ).toBe(false)
  })

  it('재생 화면 주소는 /play/<UUID>/episode, 코드 식은 소문자 UUID만', () => {
    expect(watchUrlOf('COUPANG_PLAY', EP)).toBe(
      `https://www.coupangplay.com/play/${EP}/episode`,
    )
    expect(parseProvider('COUPANG_PLAY')).toBe('COUPANG_PLAY')
    expect(parseProvider('coupang_play')).toBeNull()
    expect(isVideoIdOf('COUPANG_PLAY', EP)).toBe(true)
    expect(isVideoIdOf('COUPANG_PLAY', EP.toUpperCase())).toBe(false)
    expect(isVideoIdOf('COUPANG_PLAY', 'E003278306')).toBe(false)
    expect(isVideoIdOf('TVING', EP)).toBe(false)
    expect(isVideoIdOf('NETFLIX', EP)).toBe(false)
    expect(VIDEO_ID_PATTERN.test(EP)).toBe(true)
    expect(VIDEO_ID_PATTERN.test(EP.toUpperCase())).toBe(false)
    expect(VIDEO_ID_PATTERN.test(`${EP}/episode`)).toBe(false)
  })
})
