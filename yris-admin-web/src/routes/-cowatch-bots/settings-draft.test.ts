import { describe, expect, it } from 'vitest'
import type { CowatchTitle, EpisodeLink } from '@/schemas/cowatch-titles'
import { advancedSummaryText, waitNoticeHelpText } from './messages'
import {
  EMPTY_DRAFT,
  parseEndTrim,
  parseWaitLead,
  sameSettings,
  settingsFromDraft,
  validateDraft,
  withProvider,
  withReopen,
} from './settings-draft'
import type { SettingsDraft } from './settings-draft'

/**
 * 방 설정 폼 화면 검사 (SPEC-FDH-307-admin-fe §4 케이스 63~66·68·69·71, §3.4 방 설정).
 *
 * 범위는 서버와 같다(admin-be §3.2): 앞당김 0~180 정수, 대기 안내 10~600 정수, 방 제목 1~50 코드 포인트,
 * 안내 문구 0~200 코드 포인트(앞뒤 공백 뺌)·Cc·Zl·Zp 금지.
 */

const NEXT = '곧 다음 화가 시작돼요. 잠시만 기다려 주세요!'
const FINAL_REOPEN =
  '마지막 화예요. 곧 방이 닫히고 로비에 처음부터 새 방이 열려요.'
const FINAL_CLOSE = '마지막 화예요. 곧 방이 닫혀요. 함께 봐 주셔서 고마워요!'

const FILLED: SettingsDraft = {
  ...EMPTY_DRAFT,
  cowatchTitleId: 51,
  startId: 5001,
  endId: 5094,
  roomTitle: '진격의 거인 정주행',
}

describe('케이스 63 — 방 제목 길이', () => {
  it.each(['', '   ', '가'.repeat(51)])(
    '%j → 「방 제목은 1~50자예요.」',
    (roomTitle) => {
      const draft = { ...FILLED, roomTitle }
      expect(validateDraft(draft, undefined).roomTitle).toBe(
        '방 제목은 1~50자예요.',
      )
    },
  )

  it('50자는 통과한다(앞뒤 공백은 세지 않는다)', () => {
    expect(
      validateDraft({ ...FILLED, roomTitle: ` ${'가'.repeat(50)} ` }, undefined)
        .roomTitle,
    ).toBeUndefined()
  })
})

describe('케이스 64 — 방 제목 문자', () => {
  it.each(['진격\n정주행', '진격 정주행', '진격\u0007정주행'])(
    '%j → 줄 바꿈·보이지 않는 문자 사유',
    (roomTitle) => {
      expect(validateDraft({ ...FILLED, roomTitle }, undefined).roomTitle).toBe(
        '줄 바꿈이나 보이지 않는 문자는 쓸 수 없어요.',
      )
    },
  )
})

describe('케이스 65 — 앞당김 0~180 정수', () => {
  it.each(['181', '-1', '1.5', ''])('%j → 사유, 저장 본문 없음', (raw) => {
    const draft = { ...FILLED, endTrimSec: raw }
    expect(parseEndTrim(raw)).toBeNull()
    expect(validateDraft(draft, undefined).endTrimSec).toBe(
      '0~180 사이 정수(초)로 넣어 주세요.',
    )
    expect(settingsFromDraft(draft)).toBeNull()
  })

  it.each([
    ['0', 0],
    ['180', 180],
  ])('%s → 통과', (raw, value) => {
    expect(parseEndTrim(raw)).toBe(value)
    expect(
      validateDraft({ ...FILLED, endTrimSec: raw }, undefined).endTrimSec,
    ).toBeUndefined()
  })
})

describe('케이스 66 — 대기 안내 초 10~600 정수', () => {
  it.each(['9', '601', '1.5', ''])('%j → 사유', (raw) => {
    expect(parseWaitLead(raw)).toBeNull()
    const draft = { ...FILLED, waitLeadSec: raw }
    expect(validateDraft(draft, undefined)['waitNotice.leadSec']).toBe(
      '10~600 사이 정수(초)로 넣어 주세요.',
    )
    expect(settingsFromDraft(draft)).toBeNull()
  })

  it.each([
    ['10', 10],
    ['600', 600],
  ])('%s → 통과', (raw, value) => {
    expect(parseWaitLead(raw)).toBe(value)
    expect(
      validateDraft({ ...FILLED, waitLeadSec: raw }, undefined)[
        'waitNotice.leadSec'
      ],
    ).toBeUndefined()
  })

  it('설명의 초가 정수가 아니면 「몇 초」', () => {
    expect(waitNoticeHelpText(90, 'NETFLIX')).toBe(
      '봇이 다음 화로 넘기기 90초 전에 방 채팅으로 보내요. 저장 러닝타임이 실제보다 1~2분 길어 시청자 화면이 먼저 멈추기 때문이에요.',
    )
    expect(waitNoticeHelpText(null, 'NETFLIX')).toMatch(
      /^봇이 다음 화로 넘기기 몇 초 전에/,
    )
  })

  it('SD-30 — TVING 봇의 설명 끝 문장은 TVING 회차 정보의 초 값 기준이다', () => {
    expect(waitNoticeHelpText(120, 'TVING')).toBe(
      '봇이 다음 화로 넘기기 120초 전에 방 채팅으로 보내요. TVING 러닝타임은 TVING 회차 정보의 초 값이라 실제보다 길지 않아요.',
    )
    expect(advancedSummaryText(0, 'TVING')).toBe(
      '고급 · 회차 끝 앞당기기 0초 · TVING은 보통 앞당김을 0초로 둬요',
    )
    expect(advancedSummaryText(0, 'NETFLIX')).toBe(
      '고급 · 회차 끝 앞당기기 0초 · 저장 러닝타임이 실제보다 길면 늘려요',
    )
  })
})

describe('케이스 68 — 마지막 화 기본 문구 따라가기', () => {
  it('처음 값은 다시 열기 켬의 기본 문구', () => {
    expect(EMPTY_DRAFT.reopenAfterFinal).toBe(true)
    expect(EMPTY_DRAFT.waitLeadSec).toBe('120')
    expect(EMPTY_DRAFT.nextNoticeText).toBe(NEXT)
    expect(EMPTY_DRAFT.finalNoticeText).toBe(FINAL_REOPEN)
  })

  it('손대지 않았으면 끔 → 끔 기본 문구, 다시 켬 → 켬 기본 문구', () => {
    const off = withReopen(FILLED, false, false)
    expect(off.finalNoticeText).toBe(FINAL_CLOSE)
    expect(withReopen(off, true, false).finalNoticeText).toBe(FINAL_REOPEN)
  })
})

describe('케이스 69 — 손댄 문구 유지', () => {
  it('마지막 화 문구를 고친 뒤 다시 열기를 끄면 고친 글 그대로', () => {
    const custom = { ...FILLED, finalNoticeText: '끝! 또 만나요' }
    expect(withReopen(custom, false, true).finalNoticeText).toBe(
      '끝! 또 만나요',
    )
  })

  it('고친 글이 우연히 끔 기본 문구와 같아도 손댔으면 그대로', () => {
    const typed = { ...FILLED, finalNoticeText: FINAL_REOPEN }
    expect(withReopen(typed, false, true).finalNoticeText).toBe(FINAL_REOPEN)
    const typedClose = {
      ...FILLED,
      reopenAfterFinal: false,
      finalNoticeText: FINAL_CLOSE,
    }
    expect(withReopen(typedClose, true, true).finalNoticeText).toBe(FINAL_CLOSE)
  })
})

describe('케이스 71 — 문구 길이·문자', () => {
  const fields = [
    ['nextNoticeText', 'waitNotice.nextEpisodeText'],
    ['finalNoticeText', 'waitNotice.finalEpisodeText'],
  ] as const

  it.each(fields)(
    '%s — 201자는 「안내 문구는 200자까지예요.」',
    (key, field) => {
      expect(
        validateDraft({ ...FILLED, [key]: '가'.repeat(201) }, undefined)[field],
      ).toBe('안내 문구는 200자까지예요.')
    },
  )

  it.each(fields)('%s — 빈 칸·200자·이모지 200개는 통과', (key, field) => {
    for (const text of ['', '가'.repeat(200), '😀'.repeat(200)]) {
      expect(
        validateDraft({ ...FILLED, [key]: text }, undefined)[field],
      ).toBeUndefined()
    }
  })

  it.each(fields)('%s — 줄 바꿈은 문자 사유', (key, field) => {
    for (const text of ['다음 화\n곧', '다음 화 곧']) {
      expect(validateDraft({ ...FILLED, [key]: text }, undefined)[field]).toBe(
        '줄 바꿈이나 보이지 않는 문자는 쓸 수 없어요.',
      )
    }
  })
})

describe('W19 — 봇 OTT', () => {
  function link(provider: string, videoId: string): EpisodeLink {
    return {
      provider,
      videoId,
      titleId: provider === 'TVING' ? 'P001336142' : '81234500',
      linkSource: 'AUTO',
      goneVideoId: null,
      runtimeSec: provider === 'TVING' ? 1440 : null,
    }
  }

  /** 주술회전 꼴 — 4127은 두 OTT, 4128은 넷플릭스만, 4152는 TVING만. */
  const JUJUTSU = {
    cowatchTitleId: 17,
    published: true,
    episodes: [
      {
        cowatchEpisodeId: 4127,
        seasonNumber: 1,
        episodeNumber: 1,
        links: [link('NETFLIX', '81234567'), link('TVING', 'E003278306')],
      },
      {
        cowatchEpisodeId: 4128,
        seasonNumber: 1,
        episodeNumber: 2,
        links: [link('NETFLIX', '81234568')],
      },
      {
        cowatchEpisodeId: 4152,
        seasonNumber: 2,
        episodeNumber: 1,
        links: [link('TVING', 'E004100001')],
      },
    ],
  } as unknown as CowatchTitle

  const NETFLIX_BOT: SettingsDraft = {
    ...FILLED,
    cowatchTitleId: 17,
    startId: 4128,
    endId: 4127,
    endTrimSec: '60',
    waitLeadSec: '120',
  }

  it('새 봇은 넷플릭스다', () => {
    expect(EMPTY_DRAFT.provider).toBe('NETFLIX')
  })

  it('TVING으로 바꾸면 TVING 링크 없는 회차만 비우고, 앞당김·대기 안내 초는 그대로 둔다(SD-25)', () => {
    const next = withProvider(NETFLIX_BOT, 'TVING', JUJUTSU)
    expect(next).toStrictEqual({
      ...NETFLIX_BOT,
      provider: 'TVING',
      startId: null,
      endId: 4127,
    })
    expect(next.endTrimSec).toBe('60')
    expect(next.waitLeadSec).toBe('120')
  })

  it('시작 회차에 고른 OTT 링크가 없으면 「시작 회차에 TVING 링크가 없어요.」', () => {
    const draft = { ...NETFLIX_BOT, provider: 'TVING' as const, endId: 4152 }
    expect(validateDraft(draft, JUJUTSU).startCowatchEpisodeId).toBe(
      '시작 회차에 TVING 링크가 없어요.',
    )
    expect(
      validateDraft({ ...draft, startId: 4127 }, JUJUTSU).startCowatchEpisodeId,
    ).toBeUndefined()
    expect(
      validateDraft({ ...draft, provider: 'NETFLIX' }, JUJUTSU)
        .startCowatchEpisodeId,
    ).toBeUndefined()
  })

  it('저장 본문에 `provider`가 실리고, OTT만 바뀌어도 바뀐 설정이다', () => {
    const netflix = settingsFromDraft(NETFLIX_BOT)
    const tving = settingsFromDraft({ ...NETFLIX_BOT, provider: 'TVING' })
    expect(tving?.provider).toBe('TVING')
    if (netflix === null || tving === null) throw new Error('설정이 없다')
    expect(sameSettings(netflix, tving)).toBe(false)
  })
})

describe('저장 본문', () => {
  it('제목·문구는 앞뒤 공백을 빼고, 빈 문구는 `""`, 숫자 칸은 정수', () => {
    const settings = settingsFromDraft({
      ...FILLED,
      roomTitle: '  진격의 거인 정주행 ',
      waitLeadSec: '90',
      endTrimSec: '30',
      nextNoticeText: '   ',
      finalNoticeText: ' 끝! ',
    })
    expect(settings).toStrictEqual({
      provider: 'NETFLIX',
      cowatchTitleId: 51,
      startCowatchEpisodeId: 5001,
      endCowatchEpisodeId: 5094,
      roomTitle: '진격의 거인 정주행',
      reopenAfterFinal: true,
      endTrimSec: 30,
      waitNotice: { leadSec: 90, nextEpisodeText: '', finalEpisodeText: '끝!' },
    })
  })

  it('같은 값이면 바뀐 것이 없다', () => {
    const before = settingsFromDraft(FILLED)
    const after = settingsFromDraft({ ...FILLED, finalNoticeText: '' })
    if (before === null || after === null) throw new Error('설정이 없다')
    expect(sameSettings(before, before)).toBe(true)
    expect(sameSettings(before, after)).toBe(false)
  })
})
