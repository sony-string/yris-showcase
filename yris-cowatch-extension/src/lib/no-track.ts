/**
 * 기록 거부 표시 — 브라우저 시간대가 유럽 경제 지역·영국·스위스면 모든 서버 요청에
 * `X-Yris-No-Track: 1`을 싣는다. 서버는 이 표시가 있으면 사건을 방문자 번호 없이 남긴다.
 *
 * 시간대 목록의 정본은 웹 `yris-core-web/src/lib/no-track.ts`의 `NO_TRACK_TIME_ZONES`(나라 코드 →
 * 시간대 배열)다. 여기는 그 시간대 값을 한 집합으로 편 것이라, 그쪽을 바꾸면 여기도 함께 고친다.
 */

export const NO_TRACK_HEADER = 'X-Yris-No-Track'

export const NO_TRACK_TIME_ZONES: ReadonlySet<string> = new Set([
  'Europe/Vienna',
  'Europe/Brussels',
  'Europe/Sofia',
  'Europe/Zagreb',
  'Europe/Prague',
  'Europe/Copenhagen',
  'Europe/Tallinn',
  'Europe/Helsinki',
  'Europe/Paris',
  'Europe/Athens',
  'Europe/Budapest',
  'Europe/Rome',
  'Europe/Riga',
  'Europe/Vilnius',
  'Europe/Luxembourg',
  'Europe/Malta',
  'Europe/Amsterdam',
  'Europe/Bucharest',
  'Europe/Bratislava',
  'Europe/Ljubljana',
  'Europe/Stockholm',
  'Europe/Vaduz',
  'Europe/Oslo',
  'Europe/Zurich',
  // 키프로스
  'Asia/Nicosia',
  'Asia/Famagusta',
  'Europe/Nicosia',
  // 독일
  'Europe/Berlin',
  'Europe/Busingen',
  // 스페인
  'Europe/Madrid',
  'Africa/Ceuta',
  'Atlantic/Canary',
  // 포르투갈
  'Europe/Lisbon',
  'Atlantic/Madeira',
  'Atlantic/Azores',
  'Portugal',
  // 아일랜드
  'Europe/Dublin',
  'Eire',
  // 폴란드
  'Europe/Warsaw',
  'Poland',
  // 아이슬란드
  'Atlantic/Reykjavik',
  'Iceland',
  // 영국
  'Europe/London',
  'Europe/Belfast',
  'GB',
  'GB-Eire',
])

/** 지금 시간대가 목록에 있는가. 읽지 못하면(예외·빈 값) 목록에 없는 것으로 본다. 요청마다 다시 읽는다. */
export function isNoTrack(): boolean {
  try {
    const timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone
    return Boolean(timeZone) && NO_TRACK_TIME_ZONES.has(timeZone)
  } catch {
    return false
  }
}

/** 목록 시간대면 `{ 'X-Yris-No-Track': '1' }`, 아니면 빈 객체. 다른 값(`0` 등)은 보내지 않는다. */
export function noTrackHeaders(): Record<string, string> {
  return isNoTrack() ? { [NO_TRACK_HEADER]: '1' } : {}
}
