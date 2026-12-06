/**
 * 가입 퍼널의 화면 판정 규칙 (SPEC-FDH-128-fe §3.6 — api SPEC §3.6 표의 화면 행).
 *
 * 서버가 같은 판정을 다시 한다(ARCH §6 D-2). 여기 있는 것은 **왕복 전에 알려 주기 위한 사본**
 * 이고, 계정이 생기지 않는 보장은 서버 몫이다. 두 벌이 갈리지 않게 경계값을 같은 표에서 읽는다.
 */

/** 화면 검사도 서버와 같은 기준일을 쓴다 — 브라우저 로컬 날짜가 아니다(§3.6). */
const REFERENCE_TIME_ZONE = 'Asia/Seoul'

/** 국가를 유추하지 못했을 때의 값 — ISO 3166-1 사용자 지정 코드(ARCH §6 D-6). 선택란에서는 「응답 안 함」이다(SD-32). */
export const UNKNOWN_COUNTRY_CODE = 'ZZ'

const MINIMUM_AGE = 14

/**
 * 기준일 = `Asia/Seoul`의 오늘(`YYYY-MM-DD`).
 *
 * `en-CA` 로캘을 쓰는 이유는 그 로캘의 날짜 서식이 곧 ISO 형식이라서다 — `toISOString()`은
 * UTC로 떨어져 서울 자정 직후 30분 동안 **어제**를 돌려준다(케이스 4).
 */
export function referenceToday(now: Date = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: REFERENCE_TIME_ZONE,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(now)
}

/**
 * 만 14세 판정 — `birthDate.plusYears(14).plusDays(1) <= 기준일`이면 통과(§3.6 · SD-31).
 *
 * 14번째 생일 **다음 날**부터 통과다. 기준일은 서울 날짜 하나인데 가입자는 어느 시간대에나 있다 —
 * 생일 당일을 통과시키면 서울보다 뒤처진 시간대(최대 21시간)에서는 아직 생일 전날인 사람이
 * 가입한다. 하루를 더하면 어느 시간대에서 시도해도 만 14세가 지난 뒤에만 통과한다.
 *
 * 2월 29일생은 평년 2월 28일이 14번째 생일이다. 그 달의 마지막 날로 자르는 것이 곧 그 규칙이라
 * 별도 분기를 두지 않는다(3월 1일부터 통과). 기준일보다 뒤인 생년월일은 자연히 미달로 떨어진다.
 */
export function isAtLeastFourteen(
  birthDate: string,
  today: string = referenceToday(),
): boolean {
  return plusDays(plusYears(birthDate, MINIMUM_AGE), 1) <= today
}

/**
 * 2/2 국가 선택란 기본값 — 브라우저 로캘의 지역 서브태그, 유추 불가면 `ZZ`(§3.6).
 *
 * 서버에 묻지 않는다(ARCH §6 D-6). `es-419`처럼 지역이 숫자면 지역 서브태그가 아니므로
 * 건너뛰고, 남는 것이 없으면 미상이다.
 */
export function defaultCountryCode(
  navigatorLanguage: string | undefined,
): string {
  const region = navigatorLanguage
    ?.split('-')
    .slice(1)
    .find((subtag) => /^[A-Za-z]{2}$/.test(subtag))
  return region ? region.toUpperCase() : UNKNOWN_COUNTRY_CODE
}

/** ISO 날짜에 연을 더한다. 그 달에 없는 날짜는 그 달의 마지막 날로 내린다. */
function plusYears(isoDate: string, years: number): string {
  const [year, month, day] = isoDate.split('-').map(Number)
  if (!year || !month || !day) return isoDate
  const shifted = year + years
  // `Date.UTC(y, month, 0)`은 그 달의 마지막 날이다(month가 1-based인 채로 0일 = 전월 말일).
  const lastDayOfMonth = new Date(Date.UTC(shifted, month, 0)).getUTCDate()
  return `${String(shifted).padStart(4, '0')}-${pad(month)}-${pad(Math.min(day, lastDayOfMonth))}`
}

/** ISO 날짜에 일을 더한다. 월말·연말은 달력대로 넘어간다. */
function plusDays(isoDate: string, days: number): string {
  const [year, month, day] = isoDate.split('-').map(Number)
  if (!year || !month || !day) return isoDate
  const shifted = new Date(Date.UTC(year, month - 1, day + days))
  return `${String(shifted.getUTCFullYear()).padStart(4, '0')}-${pad(shifted.getUTCMonth() + 1)}-${pad(shifted.getUTCDate())}`
}

function pad(value: number): string {
  return String(value).padStart(2, '0')
}
