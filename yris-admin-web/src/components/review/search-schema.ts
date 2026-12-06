import { z } from 'zod'

/**
 * 검수 작업대의 좌표 — 라우트 검색 파라미터.
 *
 * 축과 선택이 주소에 실려야 딥링크 왕복이 성립한다(발신처: 개요 탭 배너·전체 검수 큐). 축을
 * 생략한 맨몸 진입은 서버의 최대 경계 규약으로 착지한다.
 */
export const reviewSearchSchema = z.object({
  boundary: z.coerce.number().int().positive().optional(),
  /** 계약 어휘 그대로 받는다 — 화면 기본값은 ko다. */
  lang: z.string().optional(),
  block: z.string().optional(),
  // 주소에서는 문자열로 오고 화면 조작에서는 불리언으로 온다.
  unreviewedOnly: z
    .preprocess(
      (value) => (typeof value === 'string' ? value === 'true' : value),
      z.boolean().optional(),
    )
    .optional(),
})

export type ReviewSearch = z.infer<typeof reviewSearchSchema>

/** 언어 기본값 — 화면 몫이다(서버는 언어를 필수로 받는다). */
export const DEFAULT_LANG = 'ko'
