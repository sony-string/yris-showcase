import { ApiError } from '@/lib/fetch-client'
import type {
  PolicyHistoryAction,
  PolicySlug,
  PolicyStatus,
} from '@/schemas/policies'
import type { PolicyLang } from './draft-state'
import { formatPolicyDateTime, formatPolicyShort } from './format'

/**
 * 약관·처리방침 화면의 문구 표 — SPEC-FDH-289-admin-fe §3.4가 원천이고 코드에서는 이 파일이 그 표다.
 *
 * 시안 문구를 글자 그대로 옮긴다. **슬러그가 분기 기준이고 한국어 문면은 화면이 정한다** — 서버의
 * `detail`은 진단용이라 그리지 않는다.
 */
export const POLICY_MESSAGES = {
  listTitle: '약관·처리방침',
  listSubtitle:
    '시행된 버전은 고칠 수 없어요. 고치려면 새 버전을 만들어 시행하세요.',
  cardFooter:
    '「—」 시행한 사람·마지막 저장이 비어 있는 버전은 SQL로 등록된 버전이에요 — 시행한 사람과 기록이 없어요.',
  noActive: '시행 중인 버전이 없어요',
  noVersions: '아직 버전이 없어요',
  newVersion: '새 버전',
  open: '열기',
  empty: '—',
  loading: '불러오는 중',
  unsaved: '저장하지 않은 변경이 있어요',
  saveBeforePublish: '저장한 뒤 시행할 수 있어요',
  editorTitle: '본문',
  editorHint: '평문 그대로 저장돼요 · 줄바꿈은 사용자 화면에 그대로 나와요',
  editorLangLabel: '본문 언어',
  previewTitle: '미리보기 · 사용자 화면',
  previewWidth: '데스크톱 폭 하나',
  previewWidthReadOnly: '데스크톱 폭 하나 · 읽기 전용',
  previewLangLabel: '미리보기 언어',
  historyTitle: '버전별 기록',
  historyEmpty: '기록이 없어요',
  historyEmptySql: 'SQL로 등록된 버전',
  publishDescription:
    '시행하면 본문을 고칠 수 없어요. 가입자 전원이 다음 접속 때 다시 동의해야 합니다.',
  deleteDescription:
    '삭제하면 되돌릴 수 없어요. 이 버전의 기록도 함께 사라져요.',
  cancel: '취소',
  save: '저장',
  publish: '지금 시행',
  delete: '삭제',
  lockTitle: '시행된 버전은 고칠 수 없어요. 고치려면 새 버전을 만드세요.',
  versionInfoTitle: '버전 정보',
  infoStatus: '상태',
  infoPublishedAt: '시행 시각',
  infoPublishedBy: '시행한 사람',
  infoLastSaved: '마지막 저장',
  leaveConfirm:
    '저장하지 않은 변경이 있어요. 이 화면을 떠나면 사라져요. 나갈까요?',
  raceAlreadyPublished:
    '다른 어드민이 이미 시행했어요. 최신 상태를 불러왔어요.',
  /** 「목록」 낱말이 목록 링크가 된다 — 앞뒤 조각을 나눠 두고 글자는 표 그대로 잇는다. */
  raceDeletedLead: '이 작성 중 버전이 삭제됐어요. ',
  raceDeletedLink: '목록',
  raceDeletedTail: '에서 다시 확인하세요.',
  raceDraftExists:
    '다른 어드민이 먼저 새 버전을 만들었어요. 이어서 쓰기로 바꿨어요.',
  versionConflict:
    '같은 번호의 버전이 이미 있어 시행할 수 없어요. 운영 담당에게 정리를 요청하세요.',
  versionNotFound: '버전을 찾을 수 없어요.',
  temporary: '일시 장애예요. 잠시 후 다시 시도하세요.',
} as const

/** 목록 표 머리 — 마지막 「열기」는 숨김 글자다. */
export const POLICY_TABLE_COLUMNS = [
  '버전',
  '상태',
  '시행 시각',
  '시행한 사람',
  '마지막 저장',
  '열기',
] as const

export const POLICY_STATUS_LABELS: Record<PolicyStatus, string> = {
  DRAFT: '작성 중',
  ACTIVE: '시행 중',
  SUPERSEDED: '지난 버전',
}

export const POLICY_HISTORY_ACTION_LABELS: Record<PolicyHistoryAction, string> =
  {
    CREATE: '만들기',
    SAVE: '저장',
    PUBLISH: '시행',
  }

/** 어드민 화면의 정책 이름. */
const POLICY_NAMES: Record<PolicySlug, string> = {
  'privacy-policy': '개인정보처리방침',
  terms: '이용약관',
}

/**
 * 미리보기 제목 — 사용자 웹 번들 값 그대로다(`yris-core-web/src/locales/ko.json`·`en.json`
 * `policy.privacy.name`·`policy.terms.name`). 사용자 웹이 바꾸면 함께 고친다.
 */
const PREVIEW_TITLES: Record<PolicyLang, Record<PolicySlug, string>> = {
  ko: { 'privacy-policy': '개인정보처리방침', terms: '이용약관' },
  en: { 'privacy-policy': 'Privacy Policy', terms: 'Terms of Service' },
}

const LANG_NAMES: Record<PolicyLang, string> = { ko: '한국어', en: '영어' }

export function policyName(slug: PolicySlug): string {
  return POLICY_NAMES[slug]
}

export function previewTitle(slug: PolicySlug, lang: PolicyLang): string {
  return PREVIEW_TITLES[lang][slug]
}

export function langName(lang: PolicyLang): string {
  return LANG_NAMES[lang]
}

/** 비어 있는 언어 묶음 이름 — 둘 다 비면 「한국어·영어」. */
export function langsName(langs: readonly PolicyLang[]): string {
  return langs.map(langName).join('·')
}

/**
 * 버전 번호 뒤 목적격 조사 — 끝자리 한자어 읽기로 고른다(§3.4).
 * 1·3·6·7·8·0(일·삼·육·칠·팔·영/십) → 「을」, 2·4·5·9(이·사·오·구) → 「를」.
 */
export function objectParticle(version: number): '을' | '를' {
  return [2, 4, 5, 9].includes(Math.abs(version) % 10) ? '를' : '을'
}

export function activeSummary(version: number, date: string): string {
  return `시행 중 v${version} · ${date}`
}

export function continueDraftLabel(version: number): string {
  return `작성 중 v${version} 이어서 쓰기`
}

export function versionTitle(slug: PolicySlug, version: number): string {
  return `${policyName(slug)} v${version}`
}

/** 작성 중 부제 — 저장 기록이 없으면 「마지막 저장 —」. */
export function lastSavedText(
  saved: { actorName: string; at: string } | null,
): string {
  return saved === null
    ? `마지막 저장 ${POLICY_MESSAGES.empty}`
    : `마지막 저장 ${saved.actorName} · ${formatPolicyShort(saved.at)}`
}

/** 마지막 저장 칸 — 목록 표·버전 정보가 쓴다. */
export function savedCell(actorName: string | null, at: string | null): string {
  return actorName === null || at === null
    ? POLICY_MESSAGES.empty
    : `${actorName} · ${formatPolicyShort(at)}`
}

/**
 * 시행본 부제. 시행한 사람이 없으면 기록 0건일 때 SQL로 넣은 버전이라고 밝히고, 기록이 있는데
 * 시행 기록만 빠졌으면(기록 실패) 「—」만 둔다.
 */
export function publishedSubtitle(
  publishedAt: string | null,
  publishedBy: string | null,
  historyCount: number,
): string {
  const at =
    publishedAt === null
      ? POLICY_MESSAGES.empty
      : formatPolicyDateTime(publishedAt)
  const by =
    publishedBy ??
    (historyCount === 0
      ? `${POLICY_MESSAGES.empty} (SQL로 등록)`
      : POLICY_MESSAGES.empty)
  return `시행 ${at} · 시행한 사람 ${by}`
}

/** 글자 수 — 유니코드 문자 단위, 「한국어 4,628자」 꼴. */
export function charCountText(lang: PolicyLang, value: string): string {
  return `${langName(lang)} ${[...value].length.toLocaleString('ko-KR')}자`
}

export function emptyBodyTitle(langs: readonly PolicyLang[]): string {
  return `${langsName(langs)} 본문이 비어 있어 시행할 수 없어요`
}

export function emptyBodyDetail(langs: readonly PolicyLang[]): string {
  return `한국어·영어 본문이 모두 있어야 「지금 시행」을 누를 수 있어요. ${langsName(langs)} 칸을 채우고 저장하세요.`
}

export function previewEmptyTitle(lang: PolicyLang): string {
  return `${langName(lang)} 본문이 비어 있어요`
}

export function previewEmptyDetail(lang: PolicyLang): string {
  return `왼쪽 ${langName(lang)} 칸을 채우면 여기에 사용자 화면 모양으로 보여요`
}

export function historyCountText(count: number): string {
  return `${count}건 · 시간순`
}

export function publishConfirmTitle(slug: PolicySlug, version: number): string {
  return `${versionTitle(slug, version)}${objectParticle(version)} 지금 시행할까요?`
}

export function deleteConfirmTitle(slug: PolicySlug, version: number): string {
  return `${versionTitle(slug, version)}(작성 중)${objectParticle(version)} 삭제할까요?`
}

export function publishedBannerTitle(
  slug: PolicySlug,
  version: number,
): string {
  return `${versionTitle(slug, version)}${objectParticle(version)} 시행했어요`
}

export function publishedBannerDetail(version: number): string {
  return `가입자 전원이 다음 접속 때 v${version}에 다시 동의해요.`
}

/**
 * 잠금 배너 둘째 줄 — 시행 중 번호를 목록 조회에서 못 얻으면 그리지 않는다(§8).
 */
export function lockDetail(
  status: PolicyStatus,
  activeVersion: number | null,
): string | null {
  if (activeVersion === null) return null
  const copy = `새 버전은 시행 중인 v${activeVersion}의 한국어·영어 본문을 복사해 시작해요.`
  return status === 'SUPERSEDED'
    ? `지난 버전은 사용자 화면에 나오지 않아요. ${copy}`
    : copy
}

/** 서버가 준 슬러그. 슬러그를 못 얻은 실패(끊김·본문 없음·스키마 위반)는 null이다. */
export function slugOf(error: unknown): string | null {
  return error instanceof ApiError ? error.type : null
}

/** 쓰기 실패의 종류 — 화면이 배너·다시 받기·편집 값 처리를 이것으로 가른다(§2 경쟁·오류). */
export type PolicyWriteFailure =
  | 'already-published'
  | 'gone'
  | 'draft-exists'
  | 'conflict'
  | 'body-missing'
  | 'temporary'

export function classifyWriteFailure(error: unknown): PolicyWriteFailure {
  switch (slugOf(error)) {
    case 'policy-version-published':
      return 'already-published'
    case 'policy-version-not-found':
      return 'gone'
    case 'policy-draft-exists':
      return 'draft-exists'
    case 'policy-version-conflict':
      return 'conflict'
    case 'policy-body-missing':
      return 'body-missing'
    default:
      // 끊김·5xx·스키마 위반(ZodError)·모르는 슬러그는 같은 조작을 다시 시도할 일이다.
      return 'temporary'
  }
}
