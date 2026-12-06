import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  customPeriod,
  normalizePeriod,
  periodInputs,
  periodSummary,
  presetPeriod,
} from './period'

/** 2026-10-28(수) 09:30:10 KST. */
const WED_0930 = Date.parse('2026-10-28T09:30:10+09:00')
/** 2026-10-26 22:00:37 KST — SPEC 케이스 1의 지금. */
const MON_2200 = Date.parse('2026-10-26T22:00:37+09:00')

afterEach(() => {
  vi.unstubAllEnvs()
})

describe('presetPeriod', () => {
  // SPEC 케이스 7 — 브라우저 시간대가 달라도 KST로 계산한다.
  it('브라우저 시간대가 LA여도 프리셋을 KST 다음 분 경계 기준으로 계산한다', () => {
    vi.stubEnv('TZ', 'America/Los_Angeles')
    // 시간대가 실제로 바뀌었는지 — 로컬 시각으로 읽으면 KST와 다른 날이다.
    expect(new Date(WED_0930).getDate()).toBe(27)

    expect(presetPeriod('15m', WED_0930)).toStrictEqual({
      from: '2026-10-28T09:16+09:00',
      to: '2026-10-28T09:31+09:00',
    })
    expect(presetPeriod('today', WED_0930)).toStrictEqual({
      from: '2026-10-28T00:00+09:00',
      to: '2026-10-28T09:31+09:00',
    })
    expect(presetPeriod('yesterday', WED_0930)).toStrictEqual({
      from: '2026-10-27T00:00+09:00',
      to: '2026-10-28T00:00+09:00',
    })
    expect(presetPeriod('week', WED_0930)).toStrictEqual({
      from: '2026-10-26T00:00+09:00',
      to: '2026-10-28T09:31+09:00',
    })
    expect(presetPeriod('month', WED_0930)).toStrictEqual({
      from: '2026-10-01T00:00+09:00',
      to: '2026-10-28T09:31+09:00',
    })
  })

  it('UTC로는 전날인 KST 이른 아침도 KST 날로 센다', () => {
    // 2026-10-28 01:10 KST = 10-27 16:10 UTC.
    const early = Date.parse('2026-10-28T01:10:00+09:00')
    expect(presetPeriod('today', early).from).toBe('2026-10-28T00:00+09:00')
  })

  it('일요일의 「이번 주」는 그 주 월요일부터다', () => {
    const sunday = Date.parse('2026-11-01T12:00:00+09:00')
    expect(presetPeriod('week', sunday).from).toBe('2026-10-26T00:00+09:00')
  })
})

describe('normalizePeriod', () => {
  // SPEC 케이스 1 — range가 없으면 7일로 바꿔 쓴다.
  it('range가 없으면 지금 기준 7일을 준다', () => {
    expect(normalizePeriod({}, MON_2200)).toStrictEqual({
      range: '7d',
      from: '2026-10-19T22:01+09:00',
      to: '2026-10-26T22:01+09:00',
    })
  })

  it('온전한 프리셋·직접 지정은 그대로 둔다(공유한 주소의 기간을 되살린다)', () => {
    expect(
      normalizePeriod(
        {
          range: '1h',
          from: '2026-10-20T10:00+09:00',
          to: '2026-10-20T11:00+09:00',
        },
        MON_2200,
      ),
    ).toBe(null)
    expect(normalizePeriod({ range: 'all' }, MON_2200)).toBe(null)
  })

  it('프리셋인데 from·to가 빠지면 그 프리셋으로, custom이면 7일로 다시 계산한다', () => {
    expect(normalizePeriod({ range: '1h' }, MON_2200)).toStrictEqual({
      range: '1h',
      from: '2026-10-26T21:01+09:00',
      to: '2026-10-26T22:01+09:00',
    })
    expect(
      normalizePeriod(
        { range: 'custom', to: '2026-10-26T21:46+09:00' },
        MON_2200,
      ),
    ).toMatchObject({ range: '7d', from: '2026-10-19T22:01+09:00' })
  })

  it('all인데 from·to가 실려 오면 뺀다', () => {
    expect(
      normalizePeriod({ range: 'all', from: '2026-10-26T21:00+09:00' }, 0),
    ).toStrictEqual({ range: 'all', from: undefined, to: undefined })
  })
})

describe('기간 요약·시각 칸', () => {
  it('요약의 끝과 끝 칸은 to − 1분이다', () => {
    const search = {
      range: '7d' as const,
      from: '2026-10-19T22:01+09:00',
      to: '2026-10-26T22:01+09:00',
    }
    expect(periodSummary(search)).toBe('7일 · 10-19 22:01 ~ 10-26 22:00')
    expect(periodInputs(search)).toStrictEqual({
      start: '2026-10-19T22:01',
      end: '2026-10-26T22:00',
    })
    expect(periodSummary({ range: 'all' })).toBe('전체 기간')
  })

  // SPEC 케이스 5·6.
  it('직접 지정은 끝에 1분을 더해 보내고, 시작이 끝보다 늦으면 거절한다', () => {
    expect(customPeriod('2026-10-26T21:00', '2026-10-26T21:45')).toStrictEqual({
      from: '2026-10-26T21:00+09:00',
      to: '2026-10-26T21:46+09:00',
    })
    expect(customPeriod('2026-10-26T21:50', '2026-10-26T21:45')).toBe(
      'reversed',
    )
    expect(customPeriod('', '2026-10-26T21:45')).toBe(null)
    expect(
      periodSummary({
        range: 'custom',
        from: '2026-10-26T21:00+09:00',
        to: '2026-10-26T21:46+09:00',
      }),
    ).toBe('직접 지정 · 10-26 21:00 ~ 10-26 21:45')
  })
})
