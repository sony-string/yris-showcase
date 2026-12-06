import { describe, expect, it } from 'vitest'
import { NO_TRACK_TIME_ZONES, isNoTrack, noTrackHeaders } from '@/lib/no-track'
import { failTimeZone, setTimeZone } from '@/test/time-zone'

/** 웹 정본 표(나라 코드 → 시간대)를 그대로 옮긴 것 — 확장 집합은 이 값들을 편 것과 같아야 한다. */
const WEB_TABLE: Record<string, readonly string[]> = {
  AT: ['Europe/Vienna'],
  BE: ['Europe/Brussels'],
  BG: ['Europe/Sofia'],
  HR: ['Europe/Zagreb'],
  CZ: ['Europe/Prague'],
  DK: ['Europe/Copenhagen'],
  EE: ['Europe/Tallinn'],
  FI: ['Europe/Helsinki'],
  FR: ['Europe/Paris'],
  GR: ['Europe/Athens'],
  HU: ['Europe/Budapest'],
  IT: ['Europe/Rome'],
  LV: ['Europe/Riga'],
  LT: ['Europe/Vilnius'],
  LU: ['Europe/Luxembourg'],
  MT: ['Europe/Malta'],
  NL: ['Europe/Amsterdam'],
  RO: ['Europe/Bucharest'],
  SK: ['Europe/Bratislava'],
  SI: ['Europe/Ljubljana'],
  SE: ['Europe/Stockholm'],
  LI: ['Europe/Vaduz'],
  NO: ['Europe/Oslo'],
  CH: ['Europe/Zurich'],
  CY: ['Asia/Nicosia', 'Asia/Famagusta', 'Europe/Nicosia'],
  DE: ['Europe/Berlin', 'Europe/Busingen'],
  ES: ['Europe/Madrid', 'Africa/Ceuta', 'Atlantic/Canary'],
  PT: ['Europe/Lisbon', 'Atlantic/Madeira', 'Atlantic/Azores', 'Portugal'],
  IE: ['Europe/Dublin', 'Eire'],
  PL: ['Europe/Warsaw', 'Poland'],
  IS: ['Atlantic/Reykjavik', 'Iceland'],
  GB: ['Europe/London', 'Europe/Belfast', 'GB', 'GB-Eire'],
}

describe('NO_TRACK_TIME_ZONES', () => {
  it('웹 표 32개 나라의 시간대 값을 편 목록과 같다(빠진 값·남는 값 없음) — #19', () => {
    expect(Object.keys(WEB_TABLE)).toHaveLength(32)
    const flattened = Object.values(WEB_TABLE).flat()
    expect([...NO_TRACK_TIME_ZONES].sort()).toEqual([...flattened].sort())
    expect(NO_TRACK_TIME_ZONES.size).toBe(flattened.length)
  })
})

describe('noTrackHeaders', () => {
  it.each([...NO_TRACK_TIME_ZONES])(
    '목록 시간대 %s면 X-Yris-No-Track: 1 — #19',
    (timeZone) => {
      setTimeZone(timeZone)

      expect(isNoTrack()).toBe(true)
      expect(noTrackHeaders()).toEqual({ 'X-Yris-No-Track': '1' })
    },
  )

  it.each([
    'Asia/Seoul',
    'America/New_York',
    'Europe/Moscow',
    'Europe/Istanbul',
  ])('목록 밖 시간대 %s면 헤더가 없다 — #19', (timeZone) => {
    setTimeZone(timeZone)

    expect(isNoTrack()).toBe(false)
    expect(noTrackHeaders()).toEqual({})
  })

  it('시간대 읽기가 예외를 던지거나 빈 값이면 헤더가 없다 — #20', () => {
    failTimeZone()
    expect(noTrackHeaders()).toEqual({})

    setTimeZone('')
    expect(noTrackHeaders()).toEqual({})
  })

  it('판정을 부를 때마다 다시 한다 — #21', () => {
    setTimeZone('Asia/Seoul')
    expect(noTrackHeaders()).toEqual({})

    setTimeZone('Europe/Paris')
    expect(noTrackHeaders()).toEqual({ 'X-Yris-No-Track': '1' })
  })
})
