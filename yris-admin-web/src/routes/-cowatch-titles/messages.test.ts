import { describe, expect, it } from 'vitest'
import { ZodError } from 'zod'
import { ApiError } from '@/lib/fetch-client'
import { NetflixExtensionError } from '@/lib/netflix-extension'
import { NetflixInputError } from '@/lib/netflix-input'
import {
  AUTO_POSTER_FAILED,
  AUTO_POSTER_NO_BACKDROP,
  COWATCH_MESSAGES,
  NO_SLUG_MESSAGE,
  TitleKindError,
  UNKNOWN_REASON_MESSAGE,
  UNKNOWN_SLUG_MESSAGE,
  HISTORY_ACTIONS,
  actionLabel,
  describeFailure,
  groupTypeLabel,
  kindLabel,
  lastErrorCodeMessage,
  numberSourceLabel,
  slugMessage,
  tmdbImageFailure,
  unusableReasonMessage,
} from './messages'

/** 문구 표 (SPEC-FDH-230-web §4 케이스 119 · §3.4). */

const SLUG_TABLE: [string, string][] = [
  ['cowatch-title-not-found', '같이보기 작품을 찾을 수 없다'],
  ['cowatch-episode-not-found', '이 회차를 찾을 수 없다. 화면을 새로 읽었다'],
  ['not-found', 'TMDB에서 이 작품을 찾을 수 없다'],
  ['cowatch-title-exists', '이미 저장된 TMDB 작품이다'],
  [
    'cowatch-title-published',
    '공개 중인 작품은 지울 수 없다. 먼저 공개를 끈다',
  ],
  [
    'netflix-episode-in-use',
    '이 작품이나 다른 같이보기 작품의 회차에 이미 붙은 넷플릭스 회차이거나, 이 칸에 이미 링크가 있다. 화면을 새로 읽었다',
  ],
  [
    'episode-link-conflict',
    '같은 같이보기 회차가 두 줄에 있거나 다른 같이보기 작품이 쓴 우리 회차다',
  ],
  ['netflix-title-already-attached', '이미 붙은 넷플릭스 작품이다'],
  [
    'netflix-title-not-attached',
    '이미 떼어진 넷플릭스 작품이다. 화면을 새로 읽었다',
  ],
  ['anime-not-found', '우리 작품을 찾을 수 없다. 다시 고른다'],
  ['netflix-input-rejected', '넷플릭스 입력을 받을 수 없다'],
  ['missing-required-field', '올릴 파일이 없다'],
  ['invalid-cover-file', 'JPEG·PNG·WebP, 5MB 이하만 올릴 수 있다'],
  ['cover-upload-failed', '이미지 저장소에 올리지 못했다. 다시 올린다'],
  ['tmdb-unavailable', 'TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다'],
  ['netflix-unavailable', '넷플릭스에 연결하지 못했다(차단·네트워크)'],
  ['netflix-changed', '넷플릭스 페이지 구조가 바뀌었거나 조회 번호가 만료됐다'],
  ['upstream-unavailable', 'DB에 연결하지 못했다. 잠시 뒤 다시 한다'],
  ['collect-timeout', '제한 시간 안에 끝내지 못해 저장하지 않았다'],
  ['invalid-request', '요청 형식이 맞지 않는다'],
  ['invalid-query', '요청 형식이 맞지 않는다'],
  // 시즌·화 번호(SD-35~SD-38)
  ['cowatch-episode-number-conflict', '번호가 겹쳐 저장하지 않았다'],
  [
    'cowatch-title-is-movie',
    '영화 작품은 시즌·화를 바꾸거나 회차를 더하고 지울 수 없다',
  ],
  [
    'cowatch-episode-not-deletable',
    'TMDB 회차는 지울 수 없다. 화면을 새로 읽었다',
  ],
  [
    'tmdb-episode-group-not-found',
    'TMDB에 이 에피소드 그룹이 없다. 「시즌 나누기」를 다시 연다',
  ],
  [
    'tmdb-episode-group-unusable',
    '고른 에피소드 그룹을 쓸 수 없다 · 쓸 수 없는 그룹이다',
  ],
]

const REASON_TABLE: [string, string][] = [
  ['MOVIE', '영화라 붙이지 않는다'],
  ['NOT_FOUND', '넷플릭스에 없는 ID다'],
  [
    'NOT_AVAILABLE',
    '관리자 브라우저에서 넷플릭스가 제공하지 않는 작품이다(제공 안 됨)',
  ],
  ['NOT_TITLE', '작품 주소가 아니다(회차·시즌 번호)'],
  ['OTHER_TITLE', '붙은 넷플릭스 작품의 회차가 아니다'],
  ['NOT_EPISODE', '회차 ID가 아니다(작품·영화 번호)'],
  ['NO_ATTACHED_TITLE', '붙은 넷플릭스 작품이 없다. 작품을 먼저 붙인다'],
]

function apiError(type: string | null, body: Record<string, unknown> = {}) {
  return new ApiError(400, type, type === null ? null : { type, ...body })
}

describe('describeFailure', () => {
  it('슬러그 26개를 표대로 옮긴다', () => {
    expect(SLUG_TABLE).toHaveLength(26)
    for (const [slug, message] of SLUG_TABLE) {
      expect(describeFailure(apiError(slug)), slug).toBe(message)
    }
  })

  it('모르는 슬러그와 슬러그 없는 실패는 각자의 폴백 문구다', () => {
    expect(describeFailure(apiError('brand-new-slug'))).toBe(
      UNKNOWN_SLUG_MESSAGE,
    )
    expect(describeFailure(apiError(null))).toBe(NO_SLUG_MESSAGE)
    expect(describeFailure(new TypeError('Failed to fetch'))).toBe(
      NO_SLUG_MESSAGE,
    )
    expect(describeFailure(new ZodError([]))).toBe(NO_SLUG_MESSAGE)
  })

  it('입력 거부 사유 7개를 표대로 옮기고 모르는 값은 폴백이다', () => {
    for (const [reason, message] of REASON_TABLE) {
      expect(
        describeFailure(apiError('netflix-input-rejected', { reason })),
        reason,
      ).toBe(message)
    }
    expect(
      describeFailure(apiError('netflix-input-rejected', { reason: 'WHAT' })),
    ).toBe(UNKNOWN_REASON_MESSAGE)
  })

  it('서버 422에 넷플릭스 작품 번호가 있으면 앞뒤 안내를 붙인다', () => {
    expect(
      describeFailure(
        apiError('netflix-input-rejected', {
          reason: 'NOT_AVAILABLE',
          netflixTitleId: 81275353,
        }),
      ),
    ).toBe(
      '붙은 넷플릭스 작품 81275353: 관리자 브라우저에서 넷플릭스가 제공하지 않는 작품이다(제공 안 됨). 이 넷플릭스 작품 떼기로 뗄 수 있다',
    )
  })

  it('같은 슬러그라도 자리마다 문구가 갈린다', () => {
    expect(describeFailure(apiError('invalid-request'))).toBe(
      '요청 형식이 맞지 않는다',
    )
    expect(describeFailure(apiError('invalid-request'), 'link-save')).toBe(
      '우리 회차가 없거나 다른 우리 작품의 회차다',
    )
    expect(slugMessage('invalid-query', 'list-query')).toBe(
      '조건을 적용할 수 없어 전체로 되돌렸다',
    )
  })
})

describe('describeFailure — 확장 실패', () => {
  const failed = (
    code: ConstructorParameters<typeof NetflixExtensionError>[0],
    reason: string | null = null,
    netflixTitleId: number | null = null,
  ) => new NetflixExtensionError(code, reason, netflixTitleId)

  it('케이스 119 — 화면이 못 읽은 넷플릭스 입력은 형식 문구다', () => {
    expect(describeFailure(new NetflixInputError())).toBe(
      '넷플릭스 주소나 ID 형식이 아니다',
    )
  })

  it('케이스 119 — failed 입력 거부는 사유 표, 나머지 셋은 슬러그 표다', () => {
    for (const [reason, message] of REASON_TABLE) {
      expect(
        describeFailure(failed('netflix-input-rejected', reason)),
        reason,
      ).toBe(message)
    }
    expect(describeFailure(failed('netflix-unavailable'))).toBe(
      '넷플릭스에 연결하지 못했다(차단·네트워크)',
    )
    expect(describeFailure(failed('netflix-changed'))).toBe(
      '넷플릭스 페이지 구조가 바뀌었거나 조회 번호가 만료됐다',
    )
    expect(describeFailure(failed('collect-timeout'))).toBe(
      '제한 시간 안에 끝내지 못해 저장하지 않았다',
    )
  })

  it('케이스 119 — 다시 수집의 입력 거부만 붙은 작품 번호와 떼기 안내를 붙인다', () => {
    const rejected = failed('netflix-input-rejected', 'NOT_AVAILABLE', 81275353)

    expect(describeFailure(rejected)).toBe(
      '관리자 브라우저에서 넷플릭스가 제공하지 않는 작품이다(제공 안 됨)',
    )
    expect(describeFailure(rejected, 'netflix-refresh')).toBe(
      '붙은 넷플릭스 작품 81275353: 관리자 브라우저에서 넷플릭스가 제공하지 않는 작품이다(제공 안 됨). 이 넷플릭스 작품 떼기로 뗄 수 있다',
    )
  })

  it.each(['other', 'netflix-refresh'] as const)(
    '케이스 119 — invalid-request·꺼짐·연결 끊김은 자리(%s)와 상관없이 같은 문구다',
    (context) => {
      expect(describeFailure(failed('invalid-request'), context)).toBe(
        '확장이 요청을 거절했다',
      )
      expect(describeFailure(failed('extension-disabled'), context)).toBe(
        '확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요',
      )
      expect(describeFailure(failed('disconnected'), context)).toBe(
        '확장과 연결이 끊겼다. 다시 시도해 주세요',
      )
    },
  )

  it('케이스 119 — 규약 어긋남은 다시 수집 밖이면 확인 못 함, 안이면 슬러그 없음과 같다', () => {
    expect(describeFailure(failed('contract-violation'))).toBe(
      '결과를 확인하지 못했다',
    )
    expect(
      describeFailure(failed('contract-violation'), 'netflix-refresh'),
    ).toBe(NO_SLUG_MESSAGE)
  })
})

describe('lastErrorCodeMessage', () => {
  it('입력 거부는 사유 없이 붙은 작품을 받을 수 없다고 적는다', () => {
    expect(lastErrorCodeMessage('netflix-input-rejected')).toBe(
      '붙은 넷플릭스 작품을 받을 수 없다',
    )
    expect(lastErrorCodeMessage('netflix-changed')).toBe(
      '넷플릭스 페이지 구조가 바뀌었거나 조회 번호가 만료됐다',
    )
  })
})

describe('영화·TMDB 배경 문구 (SD-32·SD-34)', () => {
  it.each([
    ['movie-into-tv', '영화라 붙이지 않는다'],
    ['series-into-movie', 'TV 작품이라 이 영화에 붙이지 않는다'],
    [
      'outdated-extension',
      '이 영화를 읽으려면 어드민 확장을 새 버전으로 다시 로드해 주세요',
    ],
  ] as const)(
    '케이스 119 — 종류 어긋남 %s는 표대로이고 다시 수집 안에서도 같다',
    (mismatch, message) => {
      const error = new TitleKindError(mismatch)
      expect(describeFailure(error)).toBe(message)
      expect(describeFailure(error, 'netflix-refresh')).toBe(message)
    },
  )

  it('케이스 119 — 포스터 TMDB 문구 다섯이 표대로다', () => {
    expect(AUTO_POSTER_FAILED).toStrictEqual({
      title: 'TMDB 배경으로 기본 포스터를 만들지 못했다',
      detail: '포스터 칸에서 TMDB 배경이나 파일로 넣는다',
    })
    expect(AUTO_POSTER_NO_BACKDROP).toStrictEqual({
      title: 'TMDB에 배경이 없어 기본 포스터를 만들지 않았다',
      detail: '포스터 칸에서 파일로 넣는다',
    })
    expect(COWATCH_MESSAGES.backdropsEmpty).toBe('TMDB에 고를 배경이 없다')
    expect(
      describeFailure(
        new ApiError(502, 'tmdb-unavailable', { type: 'tmdb-unavailable' }),
      ),
    ).toBe('TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다')
    expect(tmdbImageFailure('/a.jpg')).toStrictEqual({
      title: 'TMDB 이미지를 받지 못했다 · /a.jpg',
      detail: '다른 배경을 고르거나 파일로 올린다. 지금 포스터는 그대로다',
    })
  })

  it('종류 어휘는 TV·영화이고 모르는 값은 원문이다', () => {
    expect(kindLabel('TV')).toBe('TV')
    expect(kindLabel('MOVIE')).toBe('영화')
    expect(kindLabel('SHORT')).toBe('SHORT')
  })
})

describe('시즌·화 번호 문구 (SD-35~SD-38)', () => {
  it('케이스 134 — 못 쓰는 그룹 사유 셋을 표대로 옮기고 422는 사유를 뒤에 붙이며 모르는 값은 폴백이다', () => {
    expect(unusableReasonMessage('MIXED_SPECIALS')).toBe(
      '특별편과 본편이 섞인 묶음이 있다',
    )
    expect(unusableReasonMessage('DUPLICATE_EPISODE')).toBe(
      '한 회차가 두 묶음에 있다',
    )
    expect(unusableReasonMessage('NO_MAIN_EPISODES')).toBe('본편 묶음이 없다')
    expect(unusableReasonMessage('WHAT')).toBe('쓸 수 없는 그룹이다')
    expect(
      describeFailure(
        apiError('tmdb-episode-group-unusable', { reason: 'MIXED_SPECIALS' }),
      ),
    ).toBe('고른 에피소드 그룹을 쓸 수 없다 · 특별편과 본편이 섞인 묶음이 있다')
    expect(lastErrorCodeMessage('tmdb-episode-group-unusable')).toBe(
      '고른 에피소드 그룹을 쓸 수 없다',
    )
  })

  it('케이스 134 — 번호 출처와 그룹 종류 어휘, 모르는 번호 출처는 원문·모르는 종류는 표지 없음이다', () => {
    expect(numberSourceLabel('MANUAL')).toBe('직접 번호')
    expect(numberSourceLabel('TMDB')).toBe('자동')
    expect(numberSourceLabel('OTHER')).toBe('OTHER')
    expect(groupTypeLabel(6)).toBe('제작')
    expect(groupTypeLabel(5)).toBe('스토리')
    expect(groupTypeLabel(0)).toBeNull()
    expect(groupTypeLabel(9)).toBeNull()
    // 직접 추가 회차 배지는 링크 「직접」·러닝타임 「수동」·번호 「직접 번호」와 다른 이름이다.
    expect(COWATCH_MESSAGES.manuallyAdded).toBe('직접 추가')
  })

  it('케이스 134 — 새 한 일 넷은 러닝타임 수정 뒤에 이 순서로 있다', () => {
    const actions = HISTORY_ACTIONS.map((row) => row.action)
    const at = actions.indexOf('cowatch_title.runtime_update')
    expect(actions.slice(at + 1, at + 5)).toStrictEqual([
      'cowatch_title.episode_group_update',
      'cowatch_title.episode_number_update',
      'cowatch_title.episode_add',
      'cowatch_title.episode_delete',
    ])
    expect(actionLabel('cowatch_title.episode_group_update')).toBe(
      '시즌 나누기',
    )
    expect(actionLabel('cowatch_title.episode_number_update')).toBe(
      '회차 번호 고치기',
    )
    expect(actionLabel('cowatch_title.episode_add')).toBe('회차 직접 추가')
    expect(actionLabel('cowatch_title.episode_delete')).toBe(
      '직접 추가한 회차 지우기',
    )
    // TVING 한 일 셋(붙이기·다시 수집·떼기, SPEC-FDH-409-admin §3.11)과 쿠팡플레이 한 일 셋
    // (cowatch-extension#66)이 더해져 28이다.
    expect(HISTORY_ACTIONS).toHaveLength(28)
  })
})

describe('정기 갱신 한 일 (SD-40)', () => {
  it('케이스 177 — 한 일 둘은 공개 끄기 뒤에 「정기 갱신 켜기」·「정기 갱신 끄기」로 있다', () => {
    const actions = HISTORY_ACTIONS.map((row) => row.action)
    const at = actions.indexOf('cowatch_title.unpublish')
    expect(actions.slice(at + 1, at + 3)).toStrictEqual([
      'cowatch_title.auto_refresh_on',
      'cowatch_title.auto_refresh_off',
    ])
    expect(actionLabel('cowatch_title.auto_refresh_on')).toBe('정기 갱신 켜기')
    expect(actionLabel('cowatch_title.auto_refresh_off')).toBe('정기 갱신 끄기')
  })
})
