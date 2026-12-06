import { ZodError } from 'zod'
import { ApiError } from '@/lib/fetch-client'
import { NetflixExtensionError } from '@/lib/netflix-extension'
import { NetflixInputError } from '@/lib/netflix-input'
import { CoupangPlayInputError } from '@/lib/coupang-play-input'
import { TvingInputError } from '@/lib/tving-input'

/**
 * 같이보기 작품 화면의 문구 표 — SPEC-FDH-230-web §3.4가 원천이고 코드에서는 이 파일이 그 표다.
 *
 * **분기는 `type` 슬러그만 본다.** 서버 `detail`·`lastError.message`는 진단용이라 그리지 않는다.
 * 문장이 화면마다 흩어지면 표와 어긋난 사본이 남는다.
 */

export const COWATCH_MESSAGES = {
  listTitle: '같이보기 작품',
  /** 목록 머리 설명(시안 230.0 · Figma 409.A3A). */
  listDescription:
    'TMDB 회차를 뼈대로, 회차마다 OTT 링크(넷플릭스 · TVING · 쿠팡플레이) · 러닝타임 · 우리 회차 연결을 관리한다',
  /** 목록 표 바닥 안내(시안 230.0 foot · 230.7A). */
  listFoot:
    '회차 수의 기준은 TMDB 방영 회차와 직접 추가한 회차다 · 새 회차·사라진 회차는 작품 화면이나 「정기 갱신」 화면에서 다시 받아 반영한다 · 「정기 갱신」을 켠 작품만 한 번에 업데이트된다 · 실패해도 기존 링크는 지우지 않는다',
  /** 작품 화면·작품 추가 머리(시안 1A~4). */
  titlePageTitle: '같이보기 회차 수집',
  titlePageDescription:
    'TMDB 회차를 뼈대로 넷플릭스 링크 · 러닝타임 · 우리 회차 연결을 한 화면에서 끝낸다',
  loading: '불러오는 중',
  loadFailed: '불러오지 못했다',
  emptyAll: '같이보기 작품이 없다. 「작품 추가」로 시작한다',
  emptyFiltered: '조건에 맞는 작품이 없다',
  filterReset: '조건을 적용할 수 없어 전체로 되돌렸다',
  titleNotFound: '같이보기 작품을 찾을 수 없다',
  unchangedByFailure: '링크·러닝타임·연결·공개는 그대로다',
  /** TMDB를 부르는 쓰기의 대기 표시 — 서버의 45초 마감(LD-1). 넷플릭스 쪽은 확장 진행을 보인다. */
  maxWait: '최대 45초',
  runtimeFormat: '1 이상 정수(초)로 넣는다',
  tmdbMissing: 'TMDB에서 빠짐',
  noAttachedTitle: '넷플릭스 작품을 먼저 붙인다',
  titleFetchFailed: '제목을 받지 못했다',
  titleLoading: '불러오는 중',
  titleNeedsExtension: '확장이 필요해요',
  titleExtensionOff: '확장이 꺼져 있어요',
  /**
   * 「확장 없음」 배너 제목 — 넷플릭스 탭·TVING 탭·쿠팡플레이 탭·정기 갱신이 같은 글을 쓴다. 확장 하나가
   * 세 OTT를 읽어 셋을 나열한다(SPEC-FDH-409-admin §3.11, SD-29).
   */
  extensionMissing:
    '넷플릭스·TVING·쿠팡플레이를 읽으려면 어드민 확장이 필요해요',
  extensionOutdated: '어드민 확장을 새 버전으로 다시 로드해 주세요',
  extensionDisabled: '확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요',
  extensionRecheck: '다시 확인',
  none: '없음',
  noEpisodes: '방영된 회차가 없다',
  notInTmdb: 'TMDB에 없다',
  historyEmpty: '이력이 없다',
  wikidataEmpty: 'Wikidata에 이 작품의 넷플릭스 ID가 없다',
  wikidataFailed: 'Wikidata가 응답하지 않는다',
  pullNotice:
    '빈 회차가 있으면 뒤 링크가 앞으로 당겨졌을 수 있다. TMDB 제목과 넷플릭스 제목을 나란히 보고 고친다',
  noOurEpisodes:
    '이 우리 작품에는 연동할 회차가 없다. 공개와 같이보기 조회는 그대로다',
  unsavedLinks: '저장하지 않은 연결 변경이 있다. 떠나면 사라진다. 나갈까?',
  deleteBlocked: '공개 중인 작품은 지울 수 없다. 먼저 공개를 끈다',
  noReviewItems: '볼 것 없음',
  /** 영화 작품의 이름 옆 칩·회차 번호 자리(SD-32). */
  movie: '영화',
  /** 영화의 ③ — 스테퍼·목록 회차 연결 열. */
  notApplicable: '해당 없음',
  movieNoAnimeLink: '영화는 우리 회차 연결이 없다',
  /** 영화 작품의 빈 회차 행 — 입력칸 대신. */
  movieAttachHint: '넷플릭스 영화를 붙여 끼운다',
  movieUpcoming: '개봉 전이라 회차가 없다',
  /** 포스터 칸 — 고른 TMDB 배경 원본을 받는 동안. */
  tmdbImageLoading: 'TMDB 이미지 받는 중',
  /** 포스터 칸 두 개 — 작품 추가 직후 기본 포스터를 만드는 동안(SD-34). */
  autoPosterRunning: 'TMDB 배경으로 만드는 중',
  backdropsEmpty: 'TMDB에 고를 배경이 없다',
  /** ① 번호 고치기·회차 추가의 시즌·화 형식(SD-36·SD-37). */
  numberFormat: '시즌·화는 1 이상 정수로 넣는다',
  airDateFormat: '방영일은 YYYY-MM-DD로 넣는다',
  /** 직접 고친 번호(`numberSource` `MANUAL`) — 링크 「직접」·러닝타임 「수동」과 다른 이름이다. */
  numberManual: '직접 번호',
  /** 어드민이 직접 추가한 회차(`manuallyAdded`, SD-37). */
  manuallyAdded: '직접 추가',
  /** 409 겹침 목록 아래 안내(SD-38). */
  conflictGuide:
    '겹친 회차의 번호를 고치거나 직접 추가한 회차를 지운 뒤 다시 누른다',
  noEpisodeGroups: 'TMDB에 이 작품의 에피소드 그룹이 없다',
} as const

/**
 * ② TVING 탭 문구(SPEC-FDH-409-admin §3.11 · Figma 409.A1~A2). 서버 슬러그 문구는 아래 `SLUG_MESSAGES`에
 * 있다 — 여기는 화면 안내만.
 */
export const TVING_MESSAGES = {
  tab: 'TVING',
  searchLabel: 'TVING 작품 제목',
  searchPlaceholder: 'TVING 작품 제목으로 찾기',
  search: '검색',
  searchEmpty: 'TVING에서 찾지 못했어요',
  searchResults: '검색 결과',
  searchHint: 'P 작품만 · 최대 20개',
  searchFoot:
    '하나를 고르면 그 작품이 속한 묶음의 작품 목록을 묶음 순서로 보인다 · 묶음 코드가 없으면 고른 작품 하나만',
  pick: '고르기',
  bundleHint: '체크한 순서대로 붙인다 · 해제하면 번호를 당긴다',
  bundleFoot:
    '시작 회차 기본값: 첫 작품은 TVING 링크가 빈 맨 앞 회차(TMDB에서 빠진 회차 제외), 둘째부터 「앞 작품 다음」 · 회차 수가 없으면 「—」',
  attachedChip: '붙음',
  afterPrevious: '앞 작품 다음',
  versionLabel: '판',
  versionSub: '자막판',
  versionDub: '더빙판',
  versionRequired: '판을 골라야 미리보기가 켜진다',
  preview: '미리보기',
  repick: '다시 고르기',
  attach: '붙이기',
  stop: '그만두기',
  attachGuide:
    '「붙이기」는 이 미리보기에 쓴 모은 결과 그대로 한 번에 붙인다. 한 작품이라도 검사에 걸리면 전부 거절하고 아무것도 쓰지 않는다',
  previewUnsaved: '아직 저장하지 않음',
  titleSame: '제목 같음',
  titleMismatch: '≠ 제목 다름 — 같은 작품인지 본다',
  findMore: '작품 더 찾기',
  refresh: 'TVING 다시 수집',
  detach: '떼기',
  attachedHead: '붙은 TVING 작품',
  episodeHead: '회차별 TVING 링크',
  directPlaceholder: 'TVING 회차 코드(E…)나 재생 주소',
  /** 영화 작품의 직접 넣기 칸(SD-40) — 영화 코드가 곧 재생 코드다. */
  movieDirectPlaceholder: 'TVING 영화 코드(M…)나 영화 주소',
  /** 영화 작품의 TVING 탭 안내(SD-40·SD-41) — 검색·묶음·미리보기·다시 수집 없이 직접 넣기만. */
  movieGuide:
    '영화는 TVING 영화 코드(M…)나 영화 주소(/contents/M…·/player/M…)를 직접 넣는다 · 자막판·더빙판은 확장이 TVING에서 읽는다 · 검색·묶음·다시 수집은 없다',
  /** 영화 링크 떼기(T7) 안내(SD-40) — 영화의 TVING 상태는 「링크 있음·없음」 하나다. */
  movieClearNote: '영화는 링크를 떼면 붙은 TVING 영화도 함께 떼진다',
  movieTableFoot:
    'TVING 칸 = 코드(/player/M… 링크) · 직접 · 길이(초) · 영화는 링크를 떼면 붙은 TVING 영화도 함께 떼진다',
  directSet: '확인하고 넣기',
  directChecking: '확인 중',
  noAttachedTitle: 'TVING 작품을 먼저 붙여 주세요',
  tableFoot:
    'TVING 칸 = 코드(/player/E… 링크) · 자동/직접 · 사라짐 칩 · 길이(초) · TVING 제목은 저장하지 않아 표에 없다',
  goneFoot:
    'TVING 링크 코드가 그 작품 목록에 없으면 자동·직접 모두 사라짐 · 목록에 있는 링크는 길이·구간 초를 목록 값으로 갱신',
  goneCode: '사라진 코드 · 연결은 남음',
  failureNote:
    '확장이 실패를 보고해 TVING 상태 행에만 남겼다. 붙은 링크는 그대로이고 넷플릭스 실패 기록도 지우지 않는다',
  retry: '다시 시도',
} as const

/**
 * ② 쿠팡플레이 탭 문구(cowatch-extension#66 계약서 §5.4). 검색·묶음·판이 없다 — 작품 주소나 ID를
 * 붙여 넣는다. 서버 슬러그 문구는 아래 `SLUG_MESSAGES`에 있다.
 */
export const COUPANG_PLAY_MESSAGES = {
  tab: '쿠팡플레이',
  sourceLabel: '쿠팡플레이 작품 주소나 ID',
  sourcePlaceholder:
    '쿠팡플레이 작품 주소(…/titles?titleId=…)나 작품 ID를 붙여 넣기',
  sourceHint:
    '작품 하나에 그 작품의 모든 시즌 회차가 시즌·화 순으로 온다 · 더빙판은 따로인 작품이다',
  startLabel: '시작 회차',
  afterPrevious: '앞 작품 다음',
  preview: '미리보기',
  repick: '다시 고르기',
  attach: '붙이기',
  stop: '그만두기',
  attachGuide:
    '「붙이기」는 이 미리보기에 쓴 모은 결과 그대로 붙인다. 검사에 걸리면 아무것도 쓰지 않는다',
  previewUnsaved: '아직 저장하지 않음',
  titleSame: '제목 같음',
  titleMismatch: '≠ 제목 다름 — 같은 작품인지 본다',
  alreadyAttached: '이미 붙은 쿠팡플레이 작품이에요.',
  findMore: '작품 더 붙이기',
  refresh: '쿠팡플레이 다시 수집',
  detach: '떼기',
  attachedHead: '붙은 쿠팡플레이 작품',
  episodeHead: '회차별 쿠팡플레이 링크',
  directPlaceholder: '쿠팡플레이 회차 ID나 재생 주소(/play/…)',
  /** 영화 작품의 직접 넣기 칸(계약서 §14) — 영화 ID가 곧 재생 ID다. */
  movieDirectPlaceholder: '쿠팡플레이 영화 ID나 영화 주소',
  /** 영화 작품의 쿠팡플레이 탭 안내(계약서 §14) — 작품 주소 입력·미리보기·다시 수집 없이 직접 넣기만. */
  movieGuide:
    '영화는 쿠팡플레이 영화 ID나 영화 주소(/titles?titleId=…·/play/…/movie)를 직접 넣는다 · 길이는 확장이 쿠팡플레이에서 읽는다 · 미리보기·붙이기·다시 수집은 없다',
  /** 영화 링크 떼기 안내(계약서 §14) — 영화의 쿠팡플레이 상태는 「링크 있음·없음」 하나다. */
  movieClearNote: '영화는 링크를 떼면 붙은 쿠팡플레이 영화도 함께 떼진다',
  movieTableFoot:
    '쿠팡플레이 칸 = 영화 ID(/play/… 링크) · 직접 · 길이(초) · 영화는 링크를 떼면 붙은 쿠팡플레이 영화도 함께 떼진다',
  directSet: '확인하고 넣기',
  directChecking: '확인 중',
  noAttachedTitle: '쿠팡플레이 작품을 먼저 붙여 주세요',
  tableFoot:
    '쿠팡플레이 칸 = 회차 ID(/play/… 링크) · 자동/직접 · 사라짐 칩 · 길이(초) · 쿠팡플레이 제목은 저장하지 않아 표에 없다',
  goneFoot:
    '쿠팡플레이 링크 ID가 그 작품 목록에 없으면 자동·직접 모두 사라짐 · 목록에 있는 링크는 길이를 목록 값으로 갱신',
  goneCode: '사라진 ID · 연결은 남음',
  failureNote:
    '확장이 실패를 보고해 쿠팡플레이 상태 행에만 남겼다. 붙은 링크는 그대로이고 다른 OTT 실패 기록도 지우지 않는다',
  retry: '다시 시도',
} as const

/** 판(SD-13) — 와이어 `SUB`·`DUB`. 모르는 값은 원문. */
export function versionLabel(version: string | null): string {
  if (version === 'SUB') return TVING_MESSAGES.versionSub
  if (version === 'DUB') return TVING_MESSAGES.versionDub
  return version ?? COWATCH_MESSAGES.none
}

/**
 * 정기 갱신 화면의 문구(SPEC-FDH-230-web §3.4·§3.5 정기 갱신, 시안 230.7B~7G). 시안 문구를 그대로 둔
 * 줄은 시안이 원천이고, 결과 칸·이동 확인은 §3.4가 원천이다.
 */
export const REFRESH_MESSAGES = {
  title: '정기 갱신',
  description:
    '정기 갱신으로 체크한 작품을 위에서부터 하나씩 TMDB 다시 받기 → 넷플릭스 다시 수집 → TVING 다시 수집 → 쿠팡플레이 다시 수집합니다. 결과는 바로 저장되고 공개 작품이면 바로 나갑니다.',
  run: '업데이트',
  stop: '멈추기',
  rerun: '다시 업데이트',
  targetsHead: '정기 갱신 대상',
  targetsNote: '작품 목록에서 켜고 끈다',
  resultsHead: '작품별 업데이트 결과',
  resultsNote: '누르면 바로 저장 · 공개 작품은 바로 나감',
  remove: '빼기',
  keepOpen:
    '끝날 때까지 이 화면을 열어 두세요. 다른 화면으로 가면 지금 작품에서 멈춥니다.',
  leaveConfirm:
    '정기 갱신이 도는 중이다. 떠나면 지금 작품에서 멈추고 저장된 것만 남는다. 나갈까?',
  resultOnly: '결과는 이 화면에만 · 새로 고치면 사라짐',
  emptyTitle: '정기 갱신으로 체크한 작품이 없습니다',
  emptyDetail: '작품 목록의 「정기 갱신」 칸을 켜면 여기에 모입니다.',
  toList: '작품 목록으로',
  stageTmdb: 'TMDB 다시 받는 중',
  stageTving: 'TVING 수집 중',
  stageCoupangPlay: '쿠팡플레이 수집 중',
  stageUpload: '올리는 중',
  conflict: '번호가 겹쳐 아무것도 저장하지 않고 넷플릭스는 건너뛰었다',
  conflictLink: '작품 화면에서 풀기',
  titleLink: '작품 화면',
  netflixFailedTail: '기존 링크는 그대로',
  detailToggle: '자세히',
  detailGuide:
    '제목이 서로 맞는지 보고, 어긋나면 작품 화면에서 떼고 직접 넣으세요.',
  emptyLink: '비어 있음',
} as const

/** 정기 갱신 결과 칸의 칩 이름(시안 7D 그대로). */
export const REFRESH_CHIPS = {
  waiting: '대기',
  running: '진행 중',
  done: '완료',
  unchanged: '변화 없음',
  conflict: '확인 필요',
  failed: '실패',
} as const

/** 슬러그 → 문구. `invalid-request`·`invalid-query`·`netflix-input-rejected`는 맥락 함수가 가른다. */
const SLUG_MESSAGES: Record<string, string> = {
  'cowatch-title-not-found': COWATCH_MESSAGES.titleNotFound,
  'cowatch-episode-not-found': '이 회차를 찾을 수 없다. 화면을 새로 읽었다',
  'not-found': 'TMDB에서 이 작품을 찾을 수 없다',
  'cowatch-title-exists': '이미 저장된 TMDB 작품이다',
  'cowatch-title-published': COWATCH_MESSAGES.deleteBlocked,
  'netflix-episode-in-use':
    '이 작품이나 다른 같이보기 작품의 회차에 이미 붙은 넷플릭스 회차이거나, 이 칸에 이미 링크가 있다. 화면을 새로 읽었다',
  'episode-link-conflict':
    '같은 같이보기 회차가 두 줄에 있거나 다른 같이보기 작품이 쓴 우리 회차다',
  'netflix-title-already-attached': '이미 붙은 넷플릭스 작품이다',
  'netflix-title-not-attached':
    '이미 떼어진 넷플릭스 작품이다. 화면을 새로 읽었다',
  'anime-not-found': '우리 작품을 찾을 수 없다. 다시 고른다',
  'missing-required-field': '올릴 파일이 없다',
  'invalid-cover-file': 'JPEG·PNG·WebP, 5MB 이하만 올릴 수 있다',
  'cover-upload-failed': '이미지 저장소에 올리지 못했다. 다시 올린다',
  'tmdb-unavailable': 'TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
  'netflix-unavailable': '넷플릭스에 연결하지 못했다(차단·네트워크)',
  'netflix-changed': '넷플릭스 페이지 구조가 바뀌었거나 조회 번호가 만료됐다',
  'upstream-unavailable': 'DB에 연결하지 못했다. 잠시 뒤 다시 한다',
  'collect-timeout': '제한 시간 안에 끝내지 못해 저장하지 않았다',
  // 시즌·화 번호(SD-35~SD-38). 겹침은 확장 칸 `conflicts`를 목록으로 함께 보인다.
  'cowatch-episode-number-conflict': '번호가 겹쳐 저장하지 않았다',
  'cowatch-title-is-movie':
    '영화 작품은 시즌·화를 바꾸거나 회차를 더하고 지울 수 없다',
  'cowatch-episode-not-deletable':
    'TMDB 회차는 지울 수 없다. 화면을 새로 읽었다',
  'tmdb-episode-group-not-found':
    'TMDB에 이 에피소드 그룹이 없다. 「시즌 나누기」를 다시 연다',
  'tmdb-episode-group-unusable': '고른 에피소드 그룹을 쓸 수 없다',
  // TVING(SPEC-FDH-409-admin §3.11 문구 표). `tving-version-conflict`는 판 칸을 읽어 맥락 함수가 채운다.
  'tving-title-already-attached': '이미 붙은 TVING 작품이에요.',
  'tving-episode-in-use': '이 TVING 회차는 이미 다른 회차에 붙어 있어요.',
  'tving-title-not-attached': '이미 떼어진 TVING 작품이에요.',
  'tving-unavailable': 'TVING에 연결하지 못했어요. 잠시 뒤 다시 해 주세요.',
  'tving-changed': 'TVING 응답 모양이 바뀌었어요. 개발팀에 알려 주세요.',
  // 쿠팡플레이(cowatch-extension#66) — TVING 문구 표와 같은 꼴.
  'coupang-play-title-already-attached': COUPANG_PLAY_MESSAGES.alreadyAttached,
  'coupang-play-episode-in-use':
    '이 쿠팡플레이 회차는 이미 다른 회차에 붙어 있어요.',
  'coupang-play-title-not-attached': '이미 떼어진 쿠팡플레이 작품이에요.',
  'coupang-play-unavailable':
    '쿠팡플레이에 연결하지 못했어요. 잠시 뒤 다시 해 주세요.',
  'coupang-play-changed':
    '쿠팡플레이 응답 모양이 바뀌었어요. 개발팀에 알려 주세요.',
}

/** 문구 표가 아는 슬러그 39개(TVING 일곱·쿠팡플레이 여섯 포함) — 이 밖이면 「모르는 슬러그」다. */
export const KNOWN_SLUGS: readonly string[] = [
  ...Object.keys(SLUG_MESSAGES),
  'netflix-input-rejected',
  'tving-input-rejected',
  'coupang-play-input-rejected',
  'tving-version-conflict',
  'invalid-request',
  'invalid-query',
]

export const UNKNOWN_SLUG_MESSAGE = '처리하지 못했다. 다시 시도한다'
export const NO_SLUG_MESSAGE = '결과를 확인하지 못했다. 작품을 다시 읽었다'
export const FORMAT_MISMATCH_MESSAGE = '요청 형식이 맞지 않는다'
/** 화면이 넷플릭스 입력을 못 읽었다 — 확장·서버를 부르지 않았다. */
export const NETFLIX_INPUT_FORMAT_MESSAGE = '넷플릭스 주소나 ID 형식이 아니다'
/** 확장 메시지가 규약에 맞지 않는다(다시 수집 밖 — 작품을 다시 읽지 않는다). */
export const UNVERIFIED_MESSAGE = '결과를 확인하지 못했다'
export const EXTENSION_REJECTED_MESSAGE = '확장이 요청을 거절했다'
export const EXTENSION_DISCONNECTED_MESSAGE =
  '확장과 연결이 끊겼다. 다시 시도해 주세요'
/** 관리자가 툴바 팝업에서 확장을 껐다(SD-29) — 상태 칸 제목과 같은 문장이다. */
export const EXTENSION_DISABLED_MESSAGE =
  '확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요'

/** 넷플릭스 입력 거부 사유 — 확장 `failed`(MOVIE~NOT_EPISODE)와 서버 422(OTHER_TITLE·NO_ATTACHED_TITLE). */
const REASON_MESSAGES: Record<string, string> = {
  MOVIE: '영화라 붙이지 않는다',
  NOT_FOUND: '넷플릭스에 없는 ID다',
  NOT_AVAILABLE:
    '관리자 브라우저에서 넷플릭스가 제공하지 않는 작품이다(제공 안 됨)',
  NOT_TITLE: '작품 주소가 아니다(회차·시즌 번호)',
  OTHER_TITLE: '붙은 넷플릭스 작품의 회차가 아니다',
  NOT_EPISODE: '회차 ID가 아니다(작품·영화 번호)',
  NO_ATTACHED_TITLE: '붙은 넷플릭스 작품이 없다. 작품을 먼저 붙인다',
}

export const UNKNOWN_REASON_MESSAGE = '넷플릭스 입력을 받을 수 없다'

/** TVING 입력 거부 사유(§3.11) — 서버 422(`MOVIE`·`OTHER_TITLE`·`NO_ATTACHED_TITLE`)와 확장 `failed`. */
const TVING_REASON_MESSAGES: Record<string, string> = {
  MOVIE: '영화에는 TVING을 붙일 수 없어요.',
  NO_ATTACHED_TITLE: 'TVING 작품을 먼저 붙여 주세요.',
  OTHER_TITLE: '붙인 TVING 작품의 회차가 아니에요.',
  NOT_FOUND: 'TVING에 없는 작품이나 회차예요.',
  NOT_EPISODE: '회차 코드가 아니에요.',
}

export const UNKNOWN_TVING_REASON_MESSAGE = 'TVING 입력을 받을 수 없어요.'

export function tvingReasonMessage(reason: unknown): string {
  return typeof reason === 'string' && reason in TVING_REASON_MESSAGES
    ? TVING_REASON_MESSAGES[reason]
    : UNKNOWN_TVING_REASON_MESSAGE
}

/** 409 `tving-version-conflict` — 확장 칸 `version`은 붙은 판이다(§3.4). */
export function tvingVersionConflictMessage(version: unknown): string {
  const name =
    version === 'SUB' ? '자막판' : version === 'DUB' ? '더빙판' : '다른 판'
  return `이 작품엔 이미 ${name}이 붙어 있어요. 한 작품엔 한 판만 붙일 수 있어요.`
}

/** 화면이 TVING 입력을 못 읽었다 — 확장·서버를 부르지 않았다(§3.11 직접 넣기). */
export const TVING_INPUT_FORMAT_MESSAGE = '회차 코드를 넣어 주세요'

/** 영화 작품에서 TVING 입력을 못 읽었다(회차 코드 포함) — 영화 코드만 받는다(SD-40). */
export const TVING_MOVIE_INPUT_FORMAT_MESSAGE = '영화 코드를 넣어 주세요'

/**
 * 쿠팡플레이 입력 거부 사유 — 서버 422(`MOVIE`·`OTHER_TITLE`·`NO_ATTACHED_TITLE`)와 확장 `failed`
 * (`NOT_FOUND`·`NOT_TITLE`·`MOVIE`·`NOT_EPISODE`).
 */
const COUPANG_PLAY_REASON_MESSAGES: Record<string, string> = {
  MOVIE: '영화에는 쿠팡플레이를 붙일 수 없어요.',
  NO_ATTACHED_TITLE: '쿠팡플레이 작품을 먼저 붙여 주세요.',
  OTHER_TITLE: '붙인 쿠팡플레이 작품의 회차가 아니에요.',
  NOT_FOUND: '쿠팡플레이에 없는 작품이나 회차예요.',
  NOT_TITLE: '작품 주소가 아니에요(회차 ID).',
  NOT_EPISODE: '회차 ID가 아니에요(작품 ID).',
}

export const UNKNOWN_COUPANG_PLAY_REASON_MESSAGE =
  '쿠팡플레이 입력을 받을 수 없어요.'

export function coupangPlayReasonMessage(reason: unknown): string {
  return typeof reason === 'string' && reason in COUPANG_PLAY_REASON_MESSAGES
    ? COUPANG_PLAY_REASON_MESSAGES[reason]
    : UNKNOWN_COUPANG_PLAY_REASON_MESSAGE
}

/** 화면이 쿠팡플레이 입력을 못 읽었다 — 확장·서버를 부르지 않았다. */
export const COUPANG_PLAY_INPUT_FORMAT_MESSAGES = {
  title: '쿠팡플레이 작품 주소나 작품 ID를 넣어 주세요',
  episode: '쿠팡플레이 회차 ID나 재생 주소를 넣어 주세요',
  movie: '쿠팡플레이 영화 ID나 영화 주소를 넣어 주세요',
} as const

/** 쓸 수 없는 에피소드 그룹의 사유 — #28 `unusableReason`과 422 확장 칸 `reason`(ARCH LD-18). */
const UNUSABLE_REASON_MESSAGES: Record<string, string> = {
  MIXED_SPECIALS: '특별편과 본편이 섞인 묶음이 있다',
  DUPLICATE_EPISODE: '한 회차가 두 묶음에 있다',
  NO_MAIN_EPISODES: '본편 묶음이 없다',
}

export const UNKNOWN_UNUSABLE_REASON_MESSAGE = '쓸 수 없는 그룹이다'

export function unusableReasonMessage(reason: unknown): string {
  return typeof reason === 'string' && reason in UNUSABLE_REASON_MESSAGES
    ? UNUSABLE_REASON_MESSAGES[reason]
    : UNKNOWN_UNUSABLE_REASON_MESSAGE
}

/**
 * 작품 종류와 확장이 모은 모양이 어긋났다(SD-32·ARCH LD-14) — 화면이 정하는 실패라 서버에 아무것도
 * 올리지 않았다. 다시 수집이면 실패 보고도 하지 않는다.
 *
 * - `movie-into-tv`: TV 작품에 영화 모양 `collected`
 * - `series-into-movie`: 영화 작품에 영화 모양이 아닌 `collected`
 * - `outdated-extension`: 영화 작품에서 확장이 `failed` `MOVIE`(영화를 못 읽는 옛 확장)
 */
export type TitleKindMismatch =
  'movie-into-tv' | 'series-into-movie' | 'outdated-extension'

export class TitleKindError extends Error {
  readonly mismatch: TitleKindMismatch

  constructor(mismatch: TitleKindMismatch) {
    super(`작품 종류와 넷플릭스 결과가 맞지 않는다 (${mismatch})`)
    this.name = 'TitleKindError'
    this.mismatch = mismatch
  }
}

const KIND_MISMATCH_MESSAGES: Record<TitleKindMismatch, string> = {
  'movie-into-tv': REASON_MESSAGES.MOVIE,
  'series-into-movie': 'TV 작품이라 이 영화에 붙이지 않는다',
  'outdated-extension':
    '이 영화를 읽으려면 어드민 확장을 새 버전으로 다시 로드해 주세요',
}

/** 머리 배너로 펴는 안내 한 건 — 제목·본문. */
export interface NoticeText {
  title: string
  detail: string
}

/** 기본 포스터(작품 추가 직후 TMDB 배경 첫 장, SD-34)의 안내 — 목록·원본·만들기·올리기 어디서 멈춰도 같다. */
export const AUTO_POSTER_FAILED: NoticeText = {
  title: 'TMDB 배경으로 기본 포스터를 만들지 못했다',
  detail: '포스터 칸에서 TMDB 배경이나 파일로 넣는다',
}

export const AUTO_POSTER_NO_BACKDROP: NoticeText = {
  title: 'TMDB에 배경이 없어 기본 포스터를 만들지 않았다',
  detail: '포스터 칸에서 파일로 넣는다',
}

export { tmdbImageFailure } from '@/components/poster/poster-files'

/**
 * 오류를 부르는 자리 — 같은 슬러그라도 자리마다 문구가 갈린다(`invalid-request`·`invalid-query`).
 * `netflix-refresh`는 확장 실패에 붙은 작품 번호와 떼기 안내를 붙이고, 규약 어긋남을 작품 다시 읽기로
 * 다룬다(web §3.4).
 */
export type FailureContext =
  | 'link-save'
  | 'list-query'
  | 'netflix-refresh'
  | 'tving-refresh'
  | 'coupang-play-refresh'
  | 'other'

/** 서버가 슬러그를 준 실패인가. 네트워크 끊김·HTML 5xx·응답 parse 실패·확장 실패는 아니다. */
export function slugOf(error: unknown): string | null {
  return error instanceof ApiError ? error.type : null
}

export function reasonMessage(reason: unknown): string {
  return typeof reason === 'string' && reason in REASON_MESSAGES
    ? REASON_MESSAGES[reason]
    : UNKNOWN_REASON_MESSAGE
}

/** 슬러그 한 개의 문구. 슬러그가 없는 실패(null)는 `NO_SLUG_MESSAGE`다. */
export function slugMessage(
  slug: string | null,
  context: FailureContext = 'other',
): string {
  if (slug === null) return NO_SLUG_MESSAGE
  if (slug === 'invalid-request') {
    if (context === 'link-save') {
      return '우리 회차가 없거나 다른 우리 작품의 회차다'
    }
    return FORMAT_MISMATCH_MESSAGE
  }
  if (slug === 'invalid-query') {
    return context === 'list-query'
      ? COWATCH_MESSAGES.filterReset
      : FORMAT_MISMATCH_MESSAGE
  }
  return SLUG_MESSAGES[slug] ?? UNKNOWN_SLUG_MESSAGE
}

/** 입력 거부 문구 — 붙은 작품을 받을 수 없을 때는 그 번호와 떼기 안내를 붙인다. */
function rejectedMessage(reason: unknown, netflixTitleId: unknown): string {
  const text = reasonMessage(reason)
  return typeof netflixTitleId === 'number'
    ? `붙은 넷플릭스 작품 ${netflixTitleId}: ${text}. 이 넷플릭스 작품 떼기로 뗄 수 있다`
    : text
}

/** 확장 작업 실패의 문구(web §3.4 확장 실패 표). */
function extensionFailureMessage(
  error: NetflixExtensionError,
  context: FailureContext,
): string {
  switch (error.code) {
    case 'tving-input-rejected':
      return tvingReasonMessage(error.reason)
    case 'coupang-play-input-rejected':
      return coupangPlayReasonMessage(error.reason)
    case 'netflix-input-rejected':
      // 붙은 작품 번호는 다시 수집에서만 붙인다 — 미리 모으기의 실패도 작품 번호를 싣는다.
      return rejectedMessage(
        error.reason,
        context === 'netflix-refresh' ? error.netflixTitleId : null,
      )
    case 'invalid-request':
      return EXTENSION_REJECTED_MESSAGE
    case 'disconnected':
      return EXTENSION_DISCONNECTED_MESSAGE
    case 'extension-disabled':
      return EXTENSION_DISABLED_MESSAGE
    case 'contract-violation':
      return context === 'netflix-refresh' ||
        context === 'tving-refresh' ||
        context === 'coupang-play-refresh'
        ? NO_SLUG_MESSAGE
        : UNVERIFIED_MESSAGE
    default:
      return slugMessage(error.code)
  }
}

/**
 * 실패 한 건의 문구 — 확장 실패는 `code`·`reason`으로, 서버의 `netflix-input-rejected`는 확장 필드
 * `reason`으로 가른다(web §3.4).
 */
export function describeFailure(
  error: unknown,
  context: FailureContext = 'other',
): string {
  if (error instanceof NetflixInputError) return NETFLIX_INPUT_FORMAT_MESSAGE
  if (error instanceof TvingInputError) {
    return error.kind === 'movie'
      ? TVING_MOVIE_INPUT_FORMAT_MESSAGE
      : TVING_INPUT_FORMAT_MESSAGE
  }
  if (error instanceof CoupangPlayInputError) {
    return COUPANG_PLAY_INPUT_FORMAT_MESSAGES[error.target]
  }
  if (error instanceof TitleKindError) {
    return KIND_MISMATCH_MESSAGES[error.mismatch]
  }
  if (error instanceof NetflixExtensionError) {
    return extensionFailureMessage(error, context)
  }
  const slug = slugOf(error)
  if (slug === 'netflix-input-rejected' && error instanceof ApiError) {
    return rejectedMessage(error.body?.reason, error.body?.netflixTitleId)
  }
  if (slug === 'tving-input-rejected' && error instanceof ApiError) {
    return tvingReasonMessage(error.body?.reason)
  }
  if (slug === 'coupang-play-input-rejected' && error instanceof ApiError) {
    return coupangPlayReasonMessage(error.body?.reason)
  }
  if (slug === 'tving-version-conflict') {
    return tvingVersionConflictMessage(
      error instanceof ApiError ? error.body?.version : undefined,
    )
  }
  if (slug === 'tmdb-episode-group-unusable' && error instanceof ApiError) {
    return `${slugMessage(slug)} · ${unusableReasonMessage(error.body?.reason)}`
  }
  return slugMessage(slug, context)
}

/** `lastError.code`의 문구 — 같은 표를 쓰되 입력 거부만 `reason`이 없어 따로 적는다. */
export function lastErrorCodeMessage(code: string): string {
  if (code === 'netflix-input-rejected')
    return '붙은 넷플릭스 작품을 받을 수 없다'
  if (code === 'tving-input-rejected') return '붙은 TVING 작품을 받을 수 없다'
  if (code === 'coupang-play-input-rejected') {
    return '붙은 쿠팡플레이 작품을 받을 수 없다'
  }
  return slugMessage(code)
}

/** 응답 모양이 계약과 어긋난 실패 — 슬러그 없는 실패로 다룬다. */
export function isContractViolation(error: unknown): boolean {
  return error instanceof ZodError
}

export function isSlug(error: unknown, slug: string): boolean {
  return slugOf(error) === slug
}

/* 어휘 → 화면. 모르는 값은 원문 그대로다. */

function label(table: Record<string, string>, value: string | null): string {
  if (value === null) return COWATCH_MESSAGES.none
  return table[value] ?? value
}

const KIND_LABELS: Record<string, string> = {
  TV: 'TV',
  MOVIE: COWATCH_MESSAGES.movie,
}
const STATUS_LABELS: Record<string, string> = {
  OK: '정상',
  INCOMPLETE: '누락 있음',
  FAILED: '수집 실패',
}
const STAGE_LABELS: Record<string, string> = {
  TMDB: 'TMDB',
  NETFLIX: '넷플릭스',
  TVING: 'TVING',
  COUPANG_PLAY: '쿠팡플레이',
}
const FOUND_BY_LABELS: Record<string, string> = {
  WIKIDATA: 'Wikidata',
  MANUAL: '직접 입력',
  SEARCH: '검색',
}
const RUNTIME_SOURCE_LABELS: Record<string, string> = {
  TMDB: 'TMDB +2분',
  MANUAL: '수동',
}
const LINK_SOURCE_LABELS: Record<string, string> = {
  AUTO: '자동',
  MANUAL: '직접',
}
const NUMBER_SOURCE_LABELS: Record<string, string> = {
  TMDB: '자동',
  MANUAL: COWATCH_MESSAGES.numberManual,
}
/** TMDB 에피소드 그룹 종류 1~7(TMDB 문서의 Original air date~TV). */
const GROUP_TYPE_LABELS: Record<number, string> = {
  1: '방영순',
  2: '절대 순서',
  3: 'DVD',
  4: '디지털',
  5: '스토리',
  6: '제작',
  7: 'TV',
}
const UNSELECTABLE_REASON_LABELS: Record<string, string> = {
  NO_LINK: '링크 없음',
  GONE: '사라짐',
}

export const kindLabel = (value: string) => label(KIND_LABELS, value)
export const statusLabel = (value: string) => label(STATUS_LABELS, value)
export const stageLabel = (value: string) => label(STAGE_LABELS, value)
export const foundByLabel = (value: string) => label(FOUND_BY_LABELS, value)
export const runtimeSourceLabel = (value: string | null) =>
  label(RUNTIME_SOURCE_LABELS, value)
export const unselectableReasonLabel = (value: string) =>
  label(UNSELECTABLE_REASON_LABELS, value)
export const numberSourceLabel = (value: string) =>
  label(NUMBER_SOURCE_LABELS, value)

/** 그룹 종류 — 모르는 값(서버는 TMDB에 없으면 0)은 null이라 표지를 그리지 않는다. */
export function groupTypeLabel(type: number): string | null {
  return GROUP_TYPE_LABELS[type] ?? null
}

/** 링크 출처 — null이어도 `goneVideoId`가 있으면 사라짐이다. */
export function linkSourceLabel(
  linkSource: string | null,
  goneVideoId: number | null,
): string {
  if (linkSource === null) {
    return goneVideoId !== null ? '사라짐' : COWATCH_MESSAGES.none
  }
  return label(LINK_SOURCE_LABELS, linkSource)
}

/** 한 일 — 이력 거르기 목록도 이 순서다(web §3.4). */
export const HISTORY_ACTIONS: { action: string; label: string }[] = [
  { action: 'cowatch_title.create', label: '작품 추가' },
  { action: 'cowatch_title.tmdb_refresh', label: 'TMDB 다시 받기' },
  { action: 'cowatch_title.runtime_update', label: '러닝타임 수정' },
  { action: 'cowatch_title.episode_group_update', label: '시즌 나누기' },
  { action: 'cowatch_title.episode_number_update', label: '회차 번호 고치기' },
  { action: 'cowatch_title.episode_add', label: '회차 직접 추가' },
  { action: 'cowatch_title.episode_delete', label: '직접 추가한 회차 지우기' },
  { action: 'cowatch_title.netflix_attach', label: '넷플릭스 작품 붙이기' },
  { action: 'cowatch_title.netflix_refresh', label: '넷플릭스 다시 수집' },
  { action: 'cowatch_title.netflix_detach', label: '넷플릭스 작품 떼기' },
  { action: 'cowatch_title.tving_attach', label: 'TVING 작품 붙이기' },
  { action: 'cowatch_title.tving_refresh', label: 'TVING 다시 수집' },
  { action: 'cowatch_title.tving_detach', label: 'TVING 작품 떼기' },
  {
    action: 'cowatch_title.coupang_play_attach',
    label: '쿠팡플레이 작품 붙이기',
  },
  {
    action: 'cowatch_title.coupang_play_refresh',
    label: '쿠팡플레이 다시 수집',
  },
  {
    action: 'cowatch_title.coupang_play_detach',
    label: '쿠팡플레이 작품 떼기',
  },
  { action: 'cowatch_title.link_set', label: '링크 직접 넣기' },
  { action: 'cowatch_title.link_clear', label: '링크 떼기' },
  { action: 'cowatch_title.episode_links_update', label: '회차 연결 저장' },
  { action: 'cowatch_title.cover_upload', label: '목록 포스터 올리기' },
  { action: 'cowatch_title.cover_delete', label: '목록 포스터 지우기' },
  { action: 'cowatch_title.banner_upload', label: '배너 올리기' },
  { action: 'cowatch_title.banner_delete', label: '배너 지우기' },
  { action: 'cowatch_title.publish', label: '공개 켜기' },
  { action: 'cowatch_title.unpublish', label: '공개 끄기' },
  // 정기 갱신 켜고 끄기(#33, SD-40).
  { action: 'cowatch_title.auto_refresh_on', label: '정기 갱신 켜기' },
  { action: 'cowatch_title.auto_refresh_off', label: '정기 갱신 끄기' },
  { action: 'cowatch_title.delete', label: '작품 삭제' },
]

export function actionLabel(action: string): string {
  return HISTORY_ACTIONS.find((row) => row.action === action)?.label ?? action
}
