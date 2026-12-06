import type { TFunction } from 'i18next'
import { siteImageFeed } from '@/lib/kakao-share'
import type { KakaoFeed } from '@/lib/kakao-share'
import { kakaoShareUrl } from '@/lib/share-link'
import type { Heroine } from '../quiz-data'

interface StudentCouncilKakaoInput {
  /** 이벤트 경로 — `/event/student-council`. */
  path: string
  /** 결과 전 메시지의 제목·설명 — 이벤트 제목·설명. */
  title: string
  description: string
  /** 결과 히로인 — 없으면 결과 전 메시지다. */
  heroine?: Heroine
}

/**
 * 카카오톡 메시지 — 그림은 사이트 기본 그림이고 글로 이벤트·결과를 드러낸다.
 *
 * - 결과 전: 이벤트 제목·설명, 버튼 「해 보기」.
 * - 결과: 「학생회에도 구멍은 있다! 내 취향 히로인은 ○○!」, 설명은 받는 친구에게 권하는 한 줄(「너는 누구에게
 *   약할까?…」), 버튼 「결과 보기」(결과 쿼리 `?t=`)·「나도 해 보기」(시작 주소). 결과 화면의 「당신은 ~한 타입에
 *   약한 사람」은 싣지 않는다 — 받는 친구가 자기 얘기로 읽는다.
 */
export function studentCouncilKakaoFeed(
  t: TFunction,
  { path, title, description, heroine }: StudentCouncilKakaoInput,
): KakaoFeed {
  const startUrl = kakaoShareUrl(path)
  if (heroine === undefined) {
    return siteImageFeed({
      title,
      description,
      url: startUrl,
      buttons: [
        { title: t('event.studentCouncil.kakao.start'), url: startUrl },
      ],
    })
  }
  const resultUrl = kakaoShareUrl(`${path}?t=${heroine.id}`)
  return siteImageFeed({
    title: t('event.studentCouncil.kakao.resultTitle', {
      name: t(heroine.nameKey),
    }),
    description: t('event.studentCouncil.kakao.invite'),
    url: resultUrl,
    buttons: [
      { title: t('event.studentCouncil.kakao.viewResult'), url: resultUrl },
      { title: t('event.studentCouncil.kakao.tryToo'), url: startUrl },
    ],
  })
}
