import { apiRequest } from '@/lib/api-client'

/**
 * 진행도 선언 (FDH-120) — 계약 정본 = ARCH-FDH-28 §5 · PUT 멱등.
 *
 * **2xx 전체를 성공으로 취급하고 바디를 읽지 않는다** — 실서버는 204인데 규약 문서는
 * "성공 200 통일"이라 드리프트가 열려 있다(SPEC §3 ⚠️). 어느 쪽으로 정리돼도 이 코드는
 * 안 바뀐다(apiRequest가 204를 undefined로 흡수하고, 반환값을 버린다).
 */
export async function declareProgress(
  animeId: number,
  season: number,
  episode: number,
): Promise<void> {
  await apiRequest(`/v1/users/me/progress/${animeId}`, {
    method: 'PUT',
    auth: true,
    body: { season, episode },
  })
}
