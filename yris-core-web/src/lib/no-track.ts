/**
 * 기록 거부 표시 — 브라우저 시간대가 유럽 경제 지역·영국·스위스면 모든 서버 요청에
 * `X-Yris-No-Track: 1`을 싣는다. 서버는 방문자 지역을 모르므로(국가 정보 없음) 시간대로 가른다.
 * 번호를 버리는 판정은 서버 몫이다 — 이 표시는 다른 헤더와 요청 동작을 바꾸지 않는다.
 *
 * 나라 코드 집합은 GA 분석 쿠키 기본 거부 지역(`lib/gtm.ts`의 `CONSENT_DENIED_REGIONS`)과 같고, 시간대는
 * IANA `zone.tab`의 그 나라 시간대와 별칭이다. 나라 코드가 따로인 지역(올란드·스발바르·프랑스 해외
 * 지역 등)과 여러 나라 공용 이름(`CET`·`WET` 등)은 넣지 않는다 — GA 지역 목록과 같은 범위다.
 *
 * 확장 프로그램이 이 표를 그대로 쓴다. 표를 바꾸면 두 레포를 함께 고친다.
 */

export const NO_TRACK_HEADER = 'X-Yris-No-Track'

export const NO_TRACK_TIME_ZONES: Readonly<Record<string, readonly string[]>> =
  {
    AT: ['Europe/Vienna'],
    BE: ['Europe/Brussels'],
    BG: ['Europe/Sofia'],
    HR: ['Europe/Zagreb'],
    CY: ['Asia/Nicosia', 'Asia/Famagusta', 'Europe/Nicosia'],
    CZ: ['Europe/Prague'],
    DK: ['Europe/Copenhagen'],
    EE: ['Europe/Tallinn'],
    FI: ['Europe/Helsinki'],
    FR: ['Europe/Paris'],
    DE: ['Europe/Berlin', 'Europe/Busingen'],
    GR: ['Europe/Athens'],
    HU: ['Europe/Budapest'],
    IE: ['Europe/Dublin', 'Eire'],
    IT: ['Europe/Rome'],
    LV: ['Europe/Riga'],
    LT: ['Europe/Vilnius'],
    LU: ['Europe/Luxembourg'],
    MT: ['Europe/Malta'],
    NL: ['Europe/Amsterdam'],
    PL: ['Europe/Warsaw', 'Poland'],
    PT: ['Europe/Lisbon', 'Atlantic/Madeira', 'Atlantic/Azores', 'Portugal'],
    RO: ['Europe/Bucharest'],
    SK: ['Europe/Bratislava'],
    SI: ['Europe/Ljubljana'],
    ES: ['Europe/Madrid', 'Africa/Ceuta', 'Atlantic/Canary'],
    SE: ['Europe/Stockholm'],
    IS: ['Atlantic/Reykjavik', 'Iceland'],
    LI: ['Europe/Vaduz'],
    NO: ['Europe/Oslo'],
    GB: ['Europe/London', 'Europe/Belfast', 'GB', 'GB-Eire'],
    CH: ['Europe/Zurich'],
  }

const noTrackZones = new Set(Object.values(NO_TRACK_TIME_ZONES).flat())

/**
 * 브라우저 시간대가 목록에 있는가 — 부를 때마다 읽는다. 읽을 수 없으면 목록 밖으로 본다.
 *
 * 채널톡도 이 판정으로 유럽 방문자의 연결을 상담 버튼을 누를 때까지 미룬다(`lib/channel-talk.ts`).
 */
export function isNoTrackTimeZone(): boolean {
  try {
    const timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone
    return typeof timeZone === 'string' && noTrackZones.has(timeZone)
  } catch {
    return false
  }
}

/**
 * 요청마다 시간대를 읽어 목록에 있으면 거부 표시 헤더를 준다. 읽을 수 없거나 목록 밖이면 빈 객체다 —
 * 표시를 못 읽어도 요청은 그대로 나간다.
 */
export function noTrackHeaders(): Record<string, string> {
  return isNoTrackTimeZone() ? { [NO_TRACK_HEADER]: '1' } : {}
}
