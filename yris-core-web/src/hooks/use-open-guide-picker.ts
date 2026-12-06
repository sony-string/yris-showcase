import { useNavigate } from '@tanstack/react-router'
import type { EpisodeDialogFrom } from '@/lib/analytics'
import { getEpisodePicker } from '@/lib/episode-picker'
import { pickerEntry } from '@/lib/guide-entry'
import { readingHistoryAdapter, type EpisodeRef } from '@/lib/reading-history'
import { useAuthStore } from '@/stores/auth-store'

export type GuidePickerTarget = {
  animeId: number
  title: string
  coverAssetUrl: string | null
  openFrom: EpisodeDialogFrom
  /** 처음 고른 회차 — 없으면 비로그인은 로컬 최근 조회, 로그인은 1화 하한이다. */
  current?: EpisodeRef | null
}

/**
 * 작품을 눌러 가이드로 들어가는 진입(SPEC-FDH-27-entry E-f) — 회차 선택 모달을 열고, 고르면 그 회차
 * 가이드로 이동한다. 닫으면 아무 일도 없다(FR-6). 작품 목록 카드·큐레이션 카드·순위 줄이 함께 쓴다.
 *
 * 초기 회차를 주지 않으면 비로그인은 로컬 최근 조회, 로그인은 1화 하한이다 — 로그인 중 로컬 기록은
 * 낡았을 수 있어 읽지 않는다(D-40). picker 미등록이면 착지 리다이렉트로 폴백한다 — 셸이 늘 등록하므로
 * 정상 흐름에선 닿지 않는 방어 경로다.
 */
export function useOpenGuidePicker() {
  const navigate = useNavigate()

  return function openGuidePicker(target: GuidePickerTarget) {
    const picker = getEpisodePicker()
    if (picker === null) {
      void navigate({
        to: '/anime/$animeId/guide',
        params: { animeId: String(target.animeId) },
      })
      return
    }
    const { isSessionResolved, accessToken } = useAuthStore.getState()
    const isMember = isSessionResolved && accessToken !== null
    const current = target.current ??
      (isMember ? null : readingHistoryAdapter.recentView(target.animeId)) ?? {
        season: 1,
        episode: 1,
      }
    void picker
      .open({
        animeId: target.animeId,
        title: target.title,
        coverAssetUrl: target.coverAssetUrl,
        current,
        openFrom: target.openFrom,
      })
      .then((next) => {
        if (!next) return
        void navigate({
          to: '/anime/$animeId/guide/$season/$episode',
          params: {
            animeId: target.animeId,
            season: next.season,
            episode: next.episode,
          },
          state: { guideEntry: pickerEntry(next.method) },
        })
      })
  }
}
