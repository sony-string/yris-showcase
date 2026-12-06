import { afterEach, describe, expect, it, vi } from 'vitest'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { CowatchBotEvent } from '@/schemas/cowatch-bots'
import {
  accountName,
  accountWithCode,
  disconnectsToday,
  endReasonOf,
  episodeCode,
  eventText,
  rangeText,
  relativeTime,
  shortRoomId,
  statusPill,
  waitNoticeTimingText,
  withObjectParticle,
} from './display'
import { receivedText } from './messages'

/**
 * 봇 방 표기 (SPEC-FDH-307-admin-fe §4 케이스 8·27·60·103·104·128, §3.3 표기 · §3.6 표).
 *
 * 시각 기대값은 같은 표기 함수로 만든다 — 브라우저 시간대에 따라 글자가 달라지지 않게.
 */

afterEach(() => {
  vi.useRealTimers()
})

function event(type: string, detail: Record<string, unknown>): CowatchBotEvent {
  return { seq: 1, type, occurredAt: '2026-10-20T00:00:00Z', detail }
}

const S1E7 = { seasonNumber: 1, episodeNumber: 7 }
const S1E8 = { seasonNumber: 1, episodeNumber: 8 }

describe('상태 알약', () => {
  it.each([
    ['RUNNING', 'green', '운영 중'],
    ['OPENING', 'orange', '새 방 여는 중'],
    ['OFF', 'gray', '꺼짐'],
    ['PAUSED', 'gray', '알 수 없음'],
  ])('%s → %s 「%s」', (status, tone, label) => {
    expect(statusPill(status)).toStrictEqual({ tone, label })
  })
})

describe('케이스 8 — 종료 사유 6종과 모르는 값', () => {
  it.each([
    ['ADMIN', '어드민 중지', '어드민이 중지함', 'gray'],
    ['FINAL_EPISODE_ENDED', '마지막 화', '마지막 화로 끝남', 'gray'],
    ['LOGIN_REJECTED', '로그인 거절', '로그인 거절로 끝남', 'red'],
    ['LOGIN_EXPIRED', '로그인 만료', '로그인 만료로 끝남', 'red'],
    ['RECONSENT_REQUIRED', '재동의 필요', '재동의 필요로 끝남', 'red'],
    ['CRASHED', '비정상 종료', '비정상 종료', 'red'],
  ])('%s → 「%s」·「%s」(%s)', (reason, name, line, tone) => {
    const spec = endReasonOf(reason)
    expect(spec).toMatchObject({ name, line, tone, known: true })
    expect(spec.body).not.toBeNull()
  })

  it.each(['NETWORK_LOST', null])(
    '%j → 「끝남」(회색), 배너 본문 없음',
    (reason) => {
      expect(endReasonOf(reason)).toStrictEqual({
        name: '끝남',
        line: '끝남',
        tone: 'gray',
        body: null,
        known: false,
      })
    },
  )

  it('배너 본문은 §3.6 종료 사유 표 그대로다(로그인 값 글 없음, ARCH-FDH-336)', () => {
    expect(
      Object.fromEntries(
        [
          'ADMIN',
          'FINAL_EPISODE_ENDED',
          'LOGIN_REJECTED',
          'LOGIN_EXPIRED',
          'RECONSENT_REQUIRED',
          'CRASHED',
        ].map((reason) => [reason, endReasonOf(reason).body]),
      ),
    ).toStrictEqual({
      ADMIN:
        '어드민이 중지했어요. 「실행」하면 같은 설정으로 시작 회차부터 새 방을 열어요.',
      FINAL_EPISODE_ENDED:
        '마지막 화가 끝났고 다시 열기가 꺼져 있었어요. 「실행」하면 같은 설정으로 시작 회차부터 새 방을 열어요.',
      LOGIN_REJECTED:
        '봇은 1회용이에요. 다시 붙으려다 로그인 갱신이 거절돼 끝났고, 아무도 다시 띄우지 않아요. 「실행」하면 같은 설정으로 시작 회차부터 새 방을 열어요.',
      LOGIN_EXPIRED:
        '로그인 값이 만료돼 끝났고, 아무도 다시 띄우지 않아요. 「실행」하면 같은 설정으로 시작 회차부터 새 방을 열어요.',
      RECONSENT_REQUIRED:
        '봇 계정에 약관 재동의가 필요해 끝났어요. 아무도 다시 띄우지 않아요.',
      CRASHED:
        '봇 프로세스가 비정상으로 끝났고, 아무도 다시 띄우지 않아요. 원인은 최근 기록의 「봇 종료」 줄에 있어요. 「실행」하면 시작 회차부터 새 방을 열어요.',
    })
  })
})

describe('케이스 27 — 목적격 조사', () => {
  it.each([
    ['진격봇', '진격봇을'],
    ['프리렌', '프리렌을'],
    ['Aris', 'Aris을(를)'],
    ['하이큐', '하이큐를'],
    ['닉네임 없음', '닉네임 없음을'],
  ])('%s → %s', (name, expected) => {
    expect(withObjectParticle(name)).toBe(expected)
  })
})

describe('회차·범위·계정·방 번호', () => {
  it('번호가 null이면 「—」, 범위는 한 끝이라도 null이면 전체 「—」', () => {
    expect(episodeCode(S1E7)).toBe('S1E7')
    expect(episodeCode({ seasonNumber: null, episodeNumber: 7 })).toBe('—')
    const start = { cowatchEpisodeId: 1, ...S1E7, titleKo: null }
    const end = {
      cowatchEpisodeId: 2,
      seasonNumber: 4,
      episodeNumber: 35,
      titleKo: null,
    }
    expect(rangeText({ start, end })).toBe('S1E7–S4E35')
    expect(rangeText({ start, end: { ...end, seasonNumber: null } })).toBe('—')
  })

  it('닉네임 null이면 「닉네임 없음」, 코드 null이면 `#코드`를 뺀다', () => {
    expect(
      accountWithCode({ nickname: '진격봇', nicknameCode: '004213' }),
    ).toBe('진격봇 #004213')
    expect(accountWithCode({ nickname: '진격봇', nicknameCode: null })).toBe(
      '진격봇',
    )
    expect(accountWithCode({ nickname: null, nicknameCode: null })).toBe(
      '닉네임 없음',
    )
    expect(accountName({ nickname: null, nicknameCode: '1' })).toBe(
      '닉네임 없음',
    )
  })

  it('방 번호는 앞 6자 + … + 뒤 4자, 10자 이하는 그대로', () => {
    expect(shortRoomId('r_01a1b2c3d4e5f6a7b8c94d7e')).toBe('r_01a1…4d7e')
    expect(shortRoomId('r_01234567')).toBe('r_01234567')
  })
})

describe('케이스 60 — 대기 안내 요약', () => {
  it.each([
    [120, '곧!', '끝!', '다음 화 2분 전'],
    [90, '곧!', '끝!', '다음 화 1분 30초 전'],
    [120, '', '끝!', '마지막 화만 2분 전'],
    [120, '  ', '', '보내지 않음'],
  ])('%i초 · %j · %j → 「%s」', (lead, next, final, expected) => {
    expect(waitNoticeTimingText(lead, next, final)).toBe(expected)
  })
})

describe('케이스 103 — 기록 9종 글', () => {
  it.each([
    [
      'ROOM_OPENED',
      { roomTitle: '진격의 거인 정주행', episode: S1E7 },
      '방 열림',
      'plain',
      '「진격의 거인 정주행」 S1E7부터',
    ],
    [
      'NEXT_EPISODE',
      { from: S1E7, to: S1E8 },
      '다음 화로',
      'plain',
      'S1E7 → S1E8',
    ],
    [
      'DISCONNECTED',
      { code: 1012, cause: 'SERVER_CLOSED' },
      '연결 끊김',
      'orange',
      '서버 배포(1012)',
    ],
    [
      'DISCONNECTED',
      {
        code: null,
        reason: 'room-ended:EMPTY_TIMEOUT',
        cause: 'SERVER_CLOSED',
      },
      '연결 끊김',
      'orange',
      '방이 끝남(EMPTY_TIMEOUT)',
    ],
    [
      'DISCONNECTED',
      { code: 4000, cause: 'SERVER_CLOSED' },
      '연결 끊김',
      'orange',
      '서버가 연결을 닫음(4000)',
    ],
    [
      'DISCONNECTED',
      { code: null, cause: 'SERVER_CLOSED' },
      '연결 끊김',
      'orange',
      '서버가 연결을 닫음',
    ],
    [
      'DISCONNECTED',
      { code: 1006, cause: 'NETWORK' },
      '연결 끊김',
      'orange',
      '네트워크 끊김(1006)',
    ],
    [
      'DISCONNECTED',
      { code: null, reason: 'host-changed', cause: 'HOST_LOST' },
      '방장 넘어감',
      'orange',
      '방장이 다른 시청자에게 넘어갔어요',
    ],
    ['DISCONNECTED', { cause: 'OTHER' }, '연결 끊김', 'orange', ''],
    [
      'RECONNECTED',
      { afterMs: 2301 },
      '다시 붙음',
      'plain',
      '3초 뒤 다시 연결',
    ],
    [
      'LOGIN_REFRESHED',
      {},
      '로그인 갱신',
      'plain',
      '봇이 로그인 값을 새로 받았어요',
    ],
    [
      'LOGIN_REJECTED',
      { loginState: 'REJECTED' },
      '로그인 거절',
      'red',
      '로그인 갱신이 거절됐어요',
    ],
    [
      'LOGIN_REJECTED',
      { loginState: 'EXPIRED' },
      '로그인 거절',
      'red',
      '로그인 값이 만료됐어요',
    ],
    [
      'LOGIN_REJECTED',
      { loginState: 'RECONSENT_REQUIRED' },
      '로그인 거절',
      'red',
      '약관 재동의가 필요해요',
    ],
    [
      'FINAL_EPISODE_ENDED',
      { reopen: true },
      '마지막 화 끝',
      'plain',
      '마지막 화가 끝나 같은 설정으로 새 방을 열어요',
    ],
    [
      'FINAL_EPISODE_ENDED',
      { reopen: false },
      '마지막 화 끝',
      'plain',
      '마지막 화가 끝났어요',
    ],
    [
      'WAIT_NOTICE_SENT',
      { final: false, episode: S1E7 },
      '대기 안내 보냄',
      'plain',
      '다음 화 안내 · S1E7',
    ],
    [
      'WAIT_NOTICE_SENT',
      { final: true, episode: S1E8 },
      '대기 안내 보냄',
      'plain',
      '마지막 화 안내 · S1E8',
    ],
    [
      'BOT_ENDED',
      { reason: 'ADMIN', cause: null, exitCode: 0, signal: null },
      '봇 종료',
      'gray',
      '어드민 중지',
    ],
    ['UNKNOWN', { x: 1 }, '기타', 'plain', ''],
  ])('%s %o → %s(%s) %j', (type, detail, kind, tone, body) => {
    expect(eventText(event(type, detail))).toStrictEqual({ kind, tone, body })
  })

  it('칸이 없거나 모양이 다르면 그 부분만 비운다', () => {
    expect(eventText(event('ROOM_OPENED', { roomTitle: 3 })).body).toBe('')
    expect(eventText(event('NEXT_EPISODE', { from: S1E7 })).body).toBe('')
    expect(eventText(event('RECONNECTED', { afterMs: 'x' })).body).toBe('')
  })
})

describe('케이스 104 — 「봇 종료」 기록', () => {
  it.each([
    [
      { reason: 'CRASHED', cause: 'room-title-rejected' },
      '비정상 종료 · 방 제목이 금칙어로 거절됨',
      'red',
    ],
    [
      { reason: 'CRASHED', cause: 'invalid-request' },
      '비정상 종료 · invalid-request',
      'red',
    ],
    [
      { reason: 'CRASHED', cause: null, exitCode: null, signal: 'SIGKILL' },
      '비정상 종료 · 시그널 SIGKILL',
      'red',
    ],
    [{ reason: 'ADMIN', exitCode: 1 }, '어드민 중지 · 종료 코드 1', 'gray'],
    [
      { reason: 'CRASHED', cause: null, exitCode: null, signal: null },
      '비정상 종료',
      'red',
    ],
    [
      { reason: 'CRASHED', cause: 'cowatch-title-not-found' },
      '비정상 종료 · 작품을 찾을 수 없음(지웠거나 비공개)',
      'red',
    ],
  ])('%o → %s', (detail, body, tone) => {
    const text = eventText(event('BOT_ENDED', detail))
    expect(text).toStrictEqual({ kind: '봇 종료', tone, body })
    expect(text.body).not.toContain('종료 코드 null')
  })
})

describe('케이스 128 — 시각 표기', () => {
  // 2026-10-20 14:30(로컬)
  const now = new Date(2026, 9, 20, 14, 30, 0).getTime()

  it.each([
    [59_000, '방금'],
    [60_000, '1분 전'],
    [59 * 60_000, '59분 전'],
  ])('%i밀리초 전 → %s', (ago, expected) => {
    expect(relativeTime(new Date(now - ago).toISOString(), now)).toBe(expected)
  })

  it('60분 전은 오늘 HH:mm, 어제 23:59, 그제는 MM-DD HH:mm', () => {
    expect(relativeTime(new Date(now - 60 * 60_000).toISOString(), now)).toBe(
      '13:30',
    )
    const yesterday = new Date(2026, 9, 19, 23, 59).toISOString()
    expect(relativeTime(yesterday, now)).toBe('어제 23:59')
    const dayBefore = new Date(2026, 9, 18, 23, 59).toISOString()
    expect(relativeTime(dayBefore, now)).toBe(formatShortTimestamp(dayBefore))
  })

  it('받은 시각 59초 「59초 전 받음…」, 61초 「1분 전 받음…」', () => {
    expect(receivedText(0)).toBe('0초 전 받음 · 20초마다 자동')
    expect(receivedText(59)).toBe('59초 전 받음 · 20초마다 자동')
    expect(receivedText(61)).toBe('1분 전 받음 · 20초마다 자동')
  })
})

describe('오늘 끊김', () => {
  it('받은 기록 중 브라우저 날짜가 오늘인 DISCONNECTED만 센다', () => {
    const now = new Date(2026, 9, 20, 14, 30).getTime()
    const at = (date: Date) => date.toISOString()
    const events: CowatchBotEvent[] = [
      {
        ...event('DISCONNECTED', {}),
        occurredAt: at(new Date(2026, 9, 20, 9)),
      },
      { ...event('RECONNECTED', {}), occurredAt: at(new Date(2026, 9, 20, 9)) },
      {
        ...event('DISCONNECTED', {}),
        occurredAt: at(new Date(2026, 9, 19, 23, 59)),
      },
    ]
    expect(disconnectsToday(events, now)).toBe(1)
  })
})
