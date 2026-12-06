import { z } from 'zod'
import { SUPPORTED_LANGUAGES } from '@/lib/i18n'
import { authSearchSchema } from '@/schemas/auth-search'

/**
 * 루트 라우트가 소유하는 search param — 인증 모달 param에 검색 진입 언어 `lang`을 더한다.
 *
 * `lang`은 루트 라우트의 `retainSearchParams`가 화면 안 링크·이동마다 이어 붙인다. 그래서
 * `?lang=ko`로 들어온 탭의 링크가 한국어 주소를 가리키고, 구글이 한국어 주소를 sitemap
 * 밖에서도 찾는다. 지원하지 않는 값은 없는 것으로 떨어진다 — 주소창에서 사람이 고칠 수 있는 값이다.
 */
export const rootSearchSchema = authSearchSchema.extend({
  lang: z.enum(SUPPORTED_LANGUAGES).optional().catch(undefined),
})
