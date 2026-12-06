import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { plotBasisQueryOptions } from '@/api/anime'
import { animeRegistrationQueryOptions } from '@/api/anime-overview'
import { AreaError } from '@/components/AreaError'
import { groupAnilistBySeason } from '@/schemas/anime'
import type { AnimeRegistration } from '@/schemas/anime-overview'
import { OverviewCard } from './OverviewCard'
import { formatTimestamp } from './job-display'
import { OVERVIEW_MESSAGES } from './messages'

const CARD_DESCRIPTION =
  '이 작품이 어떤 위키·외부 ID·소스로 수집되는지 확인합니다. 수정은 작품 관리에서 합니다.'

function Cell({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex min-w-0 flex-col gap-1.5">
      <dt className="text-secondary text-[12px]">{label}</dt>
      <dd className="text-primary text-[14px]">{children}</dd>
    </div>
  )
}

/** 켜짐/꺼짐이 아니라 값 자체가 없을 수도 있다 — 계약이 두 토글을 선택 필드로 둔다. */
function describeToggle(isOn: boolean | undefined) {
  if (isOn === undefined) return '미설정'
  return isOn ? '켜짐' : '꺼짐'
}

function AnilistIds({
  mediaIds,
}: {
  mediaIds: AnimeRegistration['anilistMediaIds']
}) {
  if (!mediaIds || mediaIds.length === 0) {
    return <span>{OVERVIEW_MESSAGES.notRegistered}</span>
  }
  return (
    <ul className="flex flex-col gap-0.5">
      {groupAnilistBySeason(mediaIds).map((group) => (
        <li key={group.season}>
          {`시즌 ${group.season} — ${group.mediaIds.join(', ')}`}
        </li>
      ))}
    </ul>
  )
}

/**
 * 줄거리 원천 칸 — 자막 보충(SPEC-FDH-135-plot-basis-ui §2)이 켜졌는지. 회차 목록·잡 실행 카드와 같은
 * 회차 원천 조회에서 읽는다(D-13). 이 조회만 실패하면 이 칸만 실패로 그린다 — 나머지 등록 설정은 멀쩡하다.
 */
function PlotBasisSummary({ animeId }: { animeId: number }) {
  const { data, isPending, isError } = useQuery(plotBasisQueryOptions(animeId))
  if (isPending) return OVERVIEW_MESSAGES.loading
  if (isError) return '불러오지 못함'
  return data.useSubtitle ? '위키 + 자막 보충' : '위키만'
}

/** 등록 설정 카드 — 읽기 전용. 수정·재등록·철회 동선은 이 화면에 없다(FDH-135 몫). */
export function RegistrationCard({ animeId }: { animeId: string }) {
  const { data, isPending, isError, refetch } = useQuery(
    animeRegistrationQueryOptions(animeId),
  )

  if (isPending) {
    return (
      <OverviewCard title="등록 설정" description={CARD_DESCRIPTION}>
        <p className="text-secondary text-[13px]">
          {OVERVIEW_MESSAGES.loading}
        </p>
      </OverviewCard>
    )
  }

  if (isError) {
    return (
      <OverviewCard title="등록 설정" description={CARD_DESCRIPTION}>
        <AreaError
          area="등록 설정"
          onRetry={() => {
            void refetch()
          }}
        />
      </OverviewCard>
    )
  }

  return (
    <OverviewCard title="등록 설정" description={CARD_DESCRIPTION}>
      <dl
        // 소스 어댑터 칸만 내용 폭이다 — 두 토글 문구가 줄바꿈 없이 한 줄에 들어간다.
        className="grid grid-cols-[repeat(3,minmax(0,1fr))_auto_minmax(0,1fr)] gap-6"
      >
        <Cell label="위키 진입점">
          {data.wikiEntrypoint ? (
            <a
              href={data.wikiEntrypoint}
              target="_blank"
              rel="noreferrer"
              // 주소가 길면 칸을 밀어내므로 잘라 그리고 전체 값은 툴팁으로 남긴다.
              title={data.wikiEntrypoint}
              className="text-brand-coral block truncate font-mono text-[13px] underline"
            >
              {data.wikiEntrypoint.replace(/^https?:\/\//, '')}
            </a>
          ) : (
            OVERVIEW_MESSAGES.notRegistered
          )}
        </Cell>
        <Cell label="AniList ID — 시즌별">
          <AnilistIds mediaIds={data.anilistMediaIds} />
        </Cell>
        <Cell label="TMDB 시리즈">
          {data.tmdbSeriesId ?? OVERVIEW_MESSAGES.notRegistered}
        </Cell>
        <Cell label="소스 어댑터">
          {data.sourceToggles
            ? `자막 원천 ${describeToggle(data.sourceToggles.subs)} · AniList 이미지 ${describeToggle(data.sourceToggles.anilistImage)}`
            : OVERVIEW_MESSAGES.notRegistered}
        </Cell>
        <Cell label="줄거리 원천">
          <PlotBasisSummary animeId={Number(animeId)} />
        </Cell>
      </dl>

      {data.withdrawnAt && (
        <p className="border-border text-secondary border-t pt-3 text-[13px]">
          {`철회됨 · ${data.withdrawnBy ?? '알 수 없음'} · ${formatTimestamp(data.withdrawnAt)}`}
        </p>
      )}
    </OverviewCard>
  )
}
