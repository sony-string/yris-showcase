import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { declareProgress } from '@/api/progress'
import { ApiError } from '@/lib/api-client'
import { reportProgressAxisDrift } from '@/lib/observability'
import { readingHistoryAdapter } from '@/lib/reading-history'
import { track } from '@/lib/analytics'
import { useAuthStore } from '@/stores/auth-store'

interface ProgressDeclareButtonProps {
  animeId: number
  seasonNumber: number
  episodeNumber: number
}

/**
 * "여기까지 봤어요!" 진행도 선언 (FDH-120 · FR-14) — 전역이 이 화면에 배정한 유일한 쓰기.
 *
 * **진행도 읽기 0**이다(D-31 · LD-8): 현재 진행도를 조회·표시·비교하지 않으므로 하향 선언도
 * 경고 없이 그대로 보낸다(마지막 선언 우선은 서버 파생 규칙). 버튼은 상태 무관 단일 형태고,
 * 성공해도 무효화할 쿼리가 없다 — 진행도를 화면 어디서도 안 읽는다.
 *
 * 비로그인은 서버 통신 없이 로컬 어댑터의 진행도 축만 갱신한다 — 두 경로의 의미론이 같아
 * 완료 안내도 같다(ARCH-FDH-28 §5. 로그인 시 서버 병합은 FDH-28 동기화 몫).
 */
export function ProgressDeclareButton({
  animeId,
  seasonNumber,
  episodeNumber,
}: ProgressDeclareButtonProps) {
  const { t } = useTranslation()
  const isAnonymous = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken === null,
  )
  const [isLocalDone, setIsLocalDone] = useState(false)
  const mutation = useMutation({
    mutationFn: () => declareProgress(animeId, seasonNumber, episodeNumber),
    onSuccess: () => trackDeclared(),
    onError: (error) => {
      // 422 축 어긋남은 화면상 일반 오류와 동일하게 두고 **관측 이벤트만 따로** 남긴다
      // (SPEC-FDH-121-progress-fe §2 · ARCH §5). 작품 축 등록이 늦은 것을 운영이 알아차리는
      // 유일한 신호라, 이 호출을 지우는 쪽으로의 리팩토링은 계약 위반이다.
      if (error instanceof ApiError && error.status === 422) {
        reportProgressAxisDrift(animeId, seasonNumber, episodeNumber)
      }
    },
  })

  const isDone = isLocalDone || mutation.isSuccess

  function trackDeclared() {
    track('progress_declare', {
      anime_id: animeId,
      season: seasonNumber,
      episode: episodeNumber,
    })
  }

  function handleDeclareClick() {
    if (isAnonymous) {
      readingHistoryAdapter.declareProgress(animeId, {
        season: seasonNumber,
        episode: episodeNumber,
      })
      setIsLocalDone(true)
      trackDeclared()
      return
    }
    if (mutation.isPending) return
    mutation.mutate()
  }

  return (
    <section
      aria-label={t('guide.progress.regionLabel')}
      className="flex flex-col items-center gap-2"
    >
      <Button
        label={
          mutation.isPending
            ? t('progress.declare.pending')
            : t('progress.declare.submit')
        }
        variant="primary"
        isDisabled={mutation.isPending}
        onClick={handleDeclareClick}
      />
      {/* 완료·오류는 인라인 안내다 — 모달·토스트 인프라를 새로 만들지 않는다(SPEC §3). */}
      <p aria-live="polite" className="text-secondary text-sm">
        {mutation.isPending
          ? null
          : isDone
            ? t('progress.declare.done')
            : mutation.isError
              ? t('progress.error.declareFailed')
              : null}
      </p>
    </section>
  )
}
