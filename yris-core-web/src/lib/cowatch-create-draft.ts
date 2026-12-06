import { z } from 'zod'
import { OTT_PROVIDERS } from '@/lib/cowatch-ott'
import { animeTitleSchema } from '@/schemas/cowatch'

/**
 * 방 만들기 입력값의 같은 탭 보관 — 확장 설치 안내를 다녀오거나 새로고침해도 입력이 남는다.
 *
 * 비밀번호는 담지 않는다. 생성 성공·닫기·로그아웃에 지우고, 설치 안내 이동·새로고침·브라우저 뒤로
 * 가기로 닫힘에는 남긴다. 형식이 깨졌으면 지우고 빈 폼이다. 저장소 접근 예외는 삼킨다(프라이빗 모드).
 */

export const CREATE_DRAFT_STORAGE_KEY = 'yris.cowatchCreateDraft'

const createDraftSchema = z.object({
  v: z.literal(1),
  cowatchTitleId: z.number().int().nullable(),
  animeTitle: animeTitleSchema.nullable(),
  startCowatchEpisodeId: z.number().int().nullable(),
  endCowatchEpisodeId: z.number().int().nullable(),
  title: z.string(),
  visibility: z.enum(['PUBLIC', 'PRIVATE']),
  // 칸이 생기기 전 보관본에는 없다 — 기본 켬.
  joinNotice: z.boolean().default(true),
  // 방장이 누른 OTT(SPEC-FDH-409-web §3.2). 칸이 생기기 전 보관본에는 없다 — 안 고름.
  provider: z.enum(OTT_PROVIDERS).nullable().default(null),
})

/** 저장하는 모양 — 기본값이 있는 칸(`joinNotice`·`provider`)은 빠져도 된다. */
export type CreateDraft = Omit<z.input<typeof createDraftSchema>, 'v'>

export function saveCreateDraft(draft: CreateDraft): void {
  try {
    window.sessionStorage.setItem(
      CREATE_DRAFT_STORAGE_KEY,
      JSON.stringify({ v: 1, ...draft }),
    )
  } catch {
    // 저장이 막히면 복원만 없다 — 폼은 그대로 동작한다.
  }
}

/** @return 저장된 입력값, 없거나 형식이 깨졌으면 null(깨진 값은 지운다) */
export function readCreateDraft(): CreateDraft | null {
  let raw: string | null
  try {
    raw = window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)
  } catch {
    return null
  }
  if (raw === null) return null
  try {
    const parsed = createDraftSchema.safeParse(JSON.parse(raw))
    if (parsed.success) {
      const { v: _version, ...draft } = parsed.data
      void _version
      return draft
    }
  } catch {
    // 아래에서 지운다.
  }
  clearCreateDraft()
  return null
}

/**
 * 작품을 골라 둔 채 만들기를 연다 — 빈 로비 작품 칸에서 누른 작품으로 보관본을 새로 쓴다. 보관본이 이미
 * 같은 작품이면 이어 쓰도록 그대로 둔다. 같은 탭 보관이라 비회원이 로그인을 다녀와도 남는다.
 */
export function seedCreateDraft(
  cowatchTitleId: number,
  animeTitle: CreateDraft['animeTitle'],
): void {
  if (readCreateDraft()?.cowatchTitleId === cowatchTitleId) return
  saveCreateDraft({
    cowatchTitleId,
    animeTitle,
    startCowatchEpisodeId: null,
    endCowatchEpisodeId: null,
    title: '',
    visibility: 'PUBLIC',
    joinNotice: true,
    provider: null,
  })
}

export function clearCreateDraft(): void {
  try {
    window.sessionStorage.removeItem(CREATE_DRAFT_STORAGE_KEY)
  } catch {
    // 위와 같음.
  }
}
