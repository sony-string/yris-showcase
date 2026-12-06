import type { SongRow, SongSlot } from '@/schemas/song-links'

/**
 * 잔량 계수·자리 배지·목록 좁히기가 **함께 쓰는** 판정 규칙 한 벌 (SPEC §3 판정 표).
 *
 * 두 벌이면 칩에 적힌 숫자와 그 칩을 눌렀을 때 나오는 행 수가 어긋난다. **모수의 정본은
 * ARCH §4 불변식 ①**이고 이 파일은 그것을 응답 필드로 옮긴 구현식이다.
 */

/** 상태 축 — 잔량 칩 셋(처리 3갈래)과 기한 지남·사람 입력이 같은 축의 값이다. */
export const SONG_FILTERS = [
  'all',
  'action',
  'issue',
  'no-link',
  'verify-due',
  'manual',
] as const

export type SongFilter = (typeof SONG_FILTERS)[number]

export interface SongFilterState {
  filter: SongFilter
  q: string
}

/** 곡 등록 실패 — 곡이 되지 못한 카탈로그 줄이라 링크 자리가 없다. */
export function isIssueRow(song: SongRow) {
  return song.issue !== null
}

/** 사람 입력 — 재수집이 덮지 않는다. */
export function isManualSong(song: SongRow) {
  return song.provenance === 'manual'
}

/** 자리의 두 축 — 등록 실패 항목은 자리가 없어 모수 밖이다. */
export function slotsOf(song: SongRow): SongSlot[] {
  return song.slots ? [song.slots.youtube, song.slots.spotify] : []
}

/** 사용 중 — 곡·플랫폼당 ≤ 1은 계약 봉인이라 화면은 가정만 한다(ARCH §4 불변식 ③). */
export function isSlotInUse(slot: SongSlot) {
  return slot.links.some(
    (link) => link.status === 'approved' || link.status === 'manual',
  )
}

/** 소화 대기 — 그 자리를 가리키는 미소화 판정 명령이 있다(SD-11 링크 층). */
export function isSlotPending(slot: SongSlot) {
  return slot.pending !== null
}

/** 링크 없는 자리 — 처리 3갈래의 하나. 후보만 있는 자리도 아직 세울 것이 없는 자리다. */
export function isSlotWithoutLink(slot: SongSlot) {
  return !isSlotInUse(slot) && !isSlotPending(slot)
}

/** 원본 삭제됨 — 대체가 이미 섰으면(사용 중) 처리 대상이 아니다. */
export function isSlotRemoved(slot: SongSlot) {
  return (
    slot.links.some((link) => link.status === 'removed') && !isSlotInUse(slot)
  )
}

/** 화면에 그리는 행 — 사용 중과 후보뿐이다. 반려·수기 대기 행은 그리지 않는다(SD-4). */
export function visibleLinks(slot: SongSlot) {
  return slot.links.filter(
    (link) =>
      link.status === 'approved' ||
      link.status === 'manual' ||
      link.status === 'candidate',
  )
}

/** 후보만 — 펼침이 그리는 목록이다. 서버 순서(점수 내림차순)를 다시 세우지 않는다. */
export function candidateLinks(slot: SongSlot) {
  return slot.links.filter((link) => link.status === 'candidate')
}

/** 확인 기한 지남 — 처리 갈래가 아니라 준수 지표라 구분된 자리에 센다(FR-10). */
export function isSlotVerifyDue(slot: SongSlot) {
  return visibleLinks(slot).some((link) => link.verifyState === 'due')
}

/**
 * 재수집 대기 — 곡명 교정 직후 링크 키가 다음 잡까지 옛 값으로 남는 창(ARCH §7).
 * 어드민이 재승인·재입력으로 오판하지 않게 하는 표기다.
 */
export function isAwaitingRecollection(song: SongRow) {
  return (
    isManualSong(song) &&
    song.slots !== null &&
    slotsOf(song).every((slot) => slot.links.length === 0)
  )
}

/** 플랫폼 강등 — 어느 링크 행이든 켜져 있으면 작품 단위로 Spotify 수기 모드 안내를 띄운다. */
export function isPlatformDegraded(songs: SongRow[]) {
  return songs.some((song) =>
    slotsOf(song).some((slot) =>
      slot.links.some((link) => link.platformDegraded),
    ),
  )
}

/** 처리 필요 — 3갈래의 합집합이다. 확인 기한 지남**만**인 행은 들지 않는다(US-3.2). */
export function needsAction(song: SongRow) {
  return (
    isIssueRow(song) ||
    slotsOf(song).some((slot) => isSlotWithoutLink(slot) || isSlotRemoved(slot))
  )
}

/** 잔량 계수 — 처리 3갈래는 칩에, 기한 지남은 구분된 자리에 선다. 자리 갈래는 자리 수로 센다. */
export function countRemaining(songs: SongRow[]) {
  const slots = songs.flatMap(slotsOf)
  return {
    issue: songs.filter(isIssueRow).length,
    noLink: slots.filter(isSlotWithoutLink).length,
    removed: slots.filter(isSlotRemoved).length,
    verifyDue: slots.filter(isSlotVerifyDue).length,
  }
}

function matchesFilter(song: SongRow, filter: SongFilter) {
  switch (filter) {
    case 'action':
      return needsAction(song)
    case 'issue':
      return isIssueRow(song)
    case 'no-link':
      return slotsOf(song).some(isSlotWithoutLink)
    case 'verify-due':
      return slotsOf(song).some(isSlotVerifyDue)
    case 'manual':
      return isManualSong(song)
    default:
      return true
  }
}

/** 곡명·가수 검색 — 대소문자 무시 부분 일치. 모수는 표에 실리는 행 전량(등록 실패 항목 포함)이다. */
function matchesQuery(song: SongRow, q: string) {
  const needle = q.trim().toLowerCase()
  if (needle === '') return true
  return (
    song.title.toLowerCase().includes(needle) ||
    song.artist.toLowerCase().includes(needle)
  )
}

/** 두 축이 **함께** 걸린다 — 서버가 준 순서는 그대로 둔다(화면이 다시 정렬하지 않는다). */
export function narrowSongs(songs: SongRow[], { filter, q }: SongFilterState) {
  return songs.filter(
    (song) => matchesFilter(song, filter) && matchesQuery(song, q),
  )
}
