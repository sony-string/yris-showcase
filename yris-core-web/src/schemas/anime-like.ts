import { z } from 'zod'

/** 좋아요 상태 응답 (SPEC-FDH-401 §5 · 짝: `api/anime-like.ts`). 누르기·취소는 204라 본문이 없다. */
export const animeLikeSchema = z.object({ liked: z.boolean() })
