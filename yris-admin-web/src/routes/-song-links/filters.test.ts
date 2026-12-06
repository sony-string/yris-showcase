import { describe, expect, it } from 'vitest'
import type { SongLinkRow, SongRow, SongSlot } from '@/schemas/song-links'
import {
  candidateLinks,
  countRemaining,
  isAwaitingRecollection,
  isPlatformDegraded,
  isSlotInUse,
  isSlotPending,
  isSlotRemoved,
  isSlotVerifyDue,
  isSlotWithoutLink,
  narrowSongs,
} from './filters'

/**
 * 판정 규칙 한 벌의 체크포인트 (SPEC §7) — **칩 숫자와 행 수가 어긋나지 않는다.**
 * 잔량 계수·배지·필터가 같은 함수를 쓰므로 여기서 판정식 자체를 본다(케이스 5~15의 판정 축).
 */

let seq = 0

function link(overrides: Partial<SongLinkRow> = {}): SongLinkRow {
  seq += 1
  return {
    linkId: `link-${seq}`,
    platform: 'youtube',
    url: 'https://youtu.be/abc',
    matchScore: 7.5,
    status: 'candidate',
    lastVerifiedAt: '2026-08-30T17:35:45Z',
    verifyDueAt: '2026-09-20T17:35:45Z',
    verifyState: 'ok',
    platformDegraded: false,
    ...overrides,
  }
}

function slot(links: SongLinkRow[] = [], pending = false): SongSlot {
  return {
    links,
    pending: pending ? { commandType: 'song_link_confirm', url: null } : null,
  }
}

function song(overrides: Partial<SongRow> = {}): SongRow {
  seq += 1
  return {
    animeId: 23,
    title: `Song ${seq}`,
    kind: 'OP',
    artist: '',
    startOrdinal: 1,
    endOrdinal: null,
    episodeRange: '1-',
    provenance: 'collected',
    issue: null,
    actorName: null,
    songKey: `23:music-releases:song-${seq}`,
    slots: { youtube: slot(), spotify: slot() },
    ...overrides,
  }
}

function issueRow(title: string, issue: string): SongRow {
  return song({
    title,
    issue,
    startOrdinal: null,
    songKey: null,
    slots: null,
  })
}

describe('자리 판정 (케이스 5·6)', () => {
  it('사용 중 — approved·manual 행이 있다', () => {
    expect(isSlotInUse(slot([link({ status: 'approved' })]))).toBe(true)
    expect(isSlotInUse(slot([link({ status: 'manual' })]))).toBe(true)
    expect(isSlotInUse(slot([link()]))).toBe(false)
  })

  it('소화 대기 — pending이 있으면 후보가 있어도 링크 없는 자리가 아니다', () => {
    const pendingSlot = slot([], true)
    expect(isSlotPending(pendingSlot)).toBe(true)
    expect(isSlotWithoutLink(pendingSlot)).toBe(false)
  })

  it('링크 없는 자리 — 후보만 있는 자리도 아직 세울 것이 없는 자리다', () => {
    expect(isSlotWithoutLink(slot([link()]))).toBe(true)
    expect(isSlotWithoutLink(slot([link({ status: 'approved' })]))).toBe(false)
  })

  it('원본 삭제됨 — 대체 사용 중이 서면 처리 대상이 아니다', () => {
    expect(isSlotRemoved(slot([link({ status: 'removed', url: null })]))).toBe(
      true,
    )
    expect(
      isSlotRemoved(
        slot([
          link({ status: 'removed', url: null }),
          link({ status: 'approved' }),
        ]),
      ),
    ).toBe(false)
  })

  it('확인 기한 지남 — 화면에 그리는 행(사용 중·후보)만 모수다', () => {
    expect(isSlotVerifyDue(slot([link({ verifyState: 'due' })]))).toBe(true)
    // 반려됨 행의 기한 경과는 이 화면 밖이다(§8).
    expect(
      isSlotVerifyDue(slot([link({ status: 'rejected', verifyState: 'due' })])),
    ).toBe(false)
  })

  it('확인 실패는 기한 지남과 다른 값이다 — 죽음으로 읽지 않는다', () => {
    expect(isSlotVerifyDue(slot([link({ verifyState: 'failed' })]))).toBe(false)
  })
})

describe('펼침 — 후보만 (케이스 7)', () => {
  it('반려됨·수기 대기 행은 그리지 않고 서버 순서를 유지한다', () => {
    const first = link({ matchScore: 7.5 })
    const second = link({ matchScore: 4.0 })
    const rows = candidateLinks(
      slot([
        first,
        link({ status: 'rejected' }),
        second,
        link({ status: 'manual_pending', url: null, matchScore: null }),
      ]),
    )
    expect(rows).toEqual([first, second])
  })
})

describe('재수집 대기·플랫폼 강등 (케이스 9·10)', () => {
  it('사람 입력 + 두 자리 모두 링크 0건이면 재수집 대기다', () => {
    expect(isAwaitingRecollection(song({ provenance: 'manual' }))).toBe(true)
    expect(
      isAwaitingRecollection(
        song({
          provenance: 'manual',
          slots: { youtube: slot([link()]), spotify: slot() },
        }),
      ),
    ).toBe(false)
    expect(isAwaitingRecollection(song())).toBe(false)
  })

  it('어느 링크 행이든 강등이 켜져 있으면 작품 단위로 참이다', () => {
    const degraded = song({
      slots: {
        youtube: slot(),
        spotify: slot([link({ platform: 'spotify', platformDegraded: true })]),
      },
    })
    expect(isPlatformDegraded([song(), degraded])).toBe(true)
    expect(isPlatformDegraded([song()])).toBe(false)
  })
})

describe('잔량 계수와 필터 (케이스 11~14)', () => {
  const issue1 = issueRow('Sailing Day', 'music_range_unparsed')
  const issue2 = issueRow("Angel's Ladder", 'music_kind_unknown')
  const inUseBoth = song({
    title: 'Covered',
    slots: {
      youtube: slot([link({ status: 'approved' })]),
      spotify: slot([link({ status: 'manual', platform: 'spotify' })]),
    },
  })
  // 확인 기한 지남**만**인 행 — 두 자리 다 사용 중이고 due 행이 있다(US-3.2의 재료).
  const dueOnly = song({
    title: 'Due Only',
    slots: {
      youtube: slot([link({ status: 'approved', verifyState: 'due' })]),
      spotify: slot([link({ status: 'manual', platform: 'spotify' })]),
    },
  })
  const emptySlots = song({ title: 'Empty', artist: 'Maki Otsuki' })
  const removedSong = song({
    title: 'Removed',
    slots: {
      youtube: slot([link({ status: 'removed', url: null })]),
      spotify: slot([link({ status: 'approved', platform: 'spotify' })]),
    },
  })
  const songs = [issue1, issue2, inUseBoth, dueOnly, emptySlots, removedSong]

  it('처리 3갈래와 기한 지남을 각각 센다', () => {
    expect(countRemaining(songs)).toEqual({
      issue: 2,
      // Empty 2자리 + Removed의 youtube(제거만·후보 없음 → 링크 없는 자리이기도 하다) 제외:
      // removed 자리는 「사용 중 아님·대기 아님」이라 링크 없는 자리 모수에도 든다.
      noLink: 3,
      removed: 1,
      verifyDue: 1,
    })
  })

  it('처리 필요만 — 기한 지남만인 행은 남지 않는다', () => {
    const rows = narrowSongs(songs, { filter: 'action', q: '' })
    expect(rows.map((row) => row.title)).toEqual([
      'Sailing Day',
      "Angel's Ladder",
      'Empty',
      'Removed',
    ])
  })

  it('기한 지남 필터는 구분된 자리로 따로 잡힌다', () => {
    expect(
      narrowSongs(songs, { filter: 'verify-due', q: '' }).map(
        (row) => row.title,
      ),
    ).toEqual(['Due Only'])
  })

  it('필터와 검색이 함께 걸리고 서버 순서를 유지한다', () => {
    expect(
      narrowSongs(songs, { filter: 'action', q: 'maki' }).map(
        (row) => row.title,
      ),
    ).toEqual(['Empty'])
  })

  it('검색 모수는 등록 실패 항목을 포함한다', () => {
    expect(
      narrowSongs(songs, { filter: 'all', q: 'sailing' }).map(
        (row) => row.title,
      ),
    ).toEqual(['Sailing Day'])
  })

  it('사람이 넣은 곡 필터 — provenance manual만 남는다', () => {
    const manual = song({ title: 'Manual', provenance: 'manual' })
    expect(
      narrowSongs([...songs, manual], { filter: 'manual', q: '' }).map(
        (row) => row.title,
      ),
    ).toEqual(['Manual'])
  })
})
