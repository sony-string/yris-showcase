import { useState } from 'react'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { AnimePicker } from './AnimePicker'
import { LINK_STEP_TITLE, LinkEditor } from './LinkEditor'
import { StepLink } from './StepLink'
import { isMovie, titleName } from './display'
import { COWATCH_MESSAGES } from './messages'
import { Banner, StepActions, StepCard } from './ui'
import type { TitleWrites } from './use-title-writes'

/** 시안 230.3A 원문 — 머리 설명과 결과 아래 파란 안내. */
const PICK_DESCRIPTION =
  '메타 DB에서 이름으로 찾고, TMDB 통산 화수 = 우리 통산 화수로 붙인다. 공개·조회 조건은 아니다 — 이으면 조회에 우리 작품·회차 ID가 함께 나간다'
const PICK_NOTICE =
  '우리 회차 수와 같이보기 회차 수가 다르면 남는 쪽을 「매칭 안 됨」으로 보여 준다. 그 자리는 직접 지정할 수 있다. 다른 같이보기 작품이 이미 쓴 우리 회차는 건너뛰고 이어서 제안한다. 우리 작품이 없으면 건너뛰어도 공개·조회는 그대로다'

interface LinkStepPanelProps {
  title: CowatchTitle
  writes: TitleWrites
}

/**
 * ③ 우리 회차 연결(US-4) — 우리 작품을 고르면(시안 230.3A) 연결안으로 줄 표를 그린다(230.3B).
 *
 * 연결은 같이보기 조회의 보조 칸이다(SD-16) — 상태·공개 조건이 아니다. 저장은 전체 교체다.
 *
 * 영화 작품은 우리 회차 연결이 없다(SD-32) — 안내 한 줄과 바닥 버튼뿐이고 우리 작품 검색·연결안을
 * 부르지 않는다.
 */
export function LinkStepPanel({ title, writes }: LinkStepPanelProps) {
  const linkedAnimeId = title.anime?.animeId ?? null
  const [selectedAnimeId, setSelectedAnimeId] = useState(linkedAnimeId)

  // 저장·끊기로 이은 작품이 바뀌면 고른 작품도 따라간다(렌더 중 조정 패턴).
  const [appliedAnimeId, setAppliedAnimeId] = useState(linkedAnimeId)
  if (linkedAnimeId !== appliedAnimeId) {
    setAppliedAnimeId(linkedAnimeId)
    setSelectedAnimeId(linkedAnimeId)
  }

  if (isMovie(title)) {
    return (
      <>
        <StepCard title={LINK_STEP_TITLE}>
          <p role="status" className="text-primary text-[12px] font-bold">
            {COWATCH_MESSAGES.movieNoAnimeLink}
          </p>
        </StepCard>
        <StepActions>
          <StepLink title={title} step={2} label="이전" />
          <StepLink title={title} step={4} label="다음 단계" isPrimary />
        </StepActions>
      </>
    )
  }

  if (selectedAnimeId !== null) {
    return (
      <LinkEditor
        key={selectedAnimeId}
        animeId={selectedAnimeId}
        title={title}
        writes={writes}
        onChangeAnime={() => setSelectedAnimeId(null)}
      />
    )
  }

  return (
    <>
      <StepCard title={LINK_STEP_TITLE} description={PICK_DESCRIPTION}>
        <div className="flex flex-col gap-[14px] pt-1">
          <AnimePicker
            initialQuery={titleName(title)}
            selectedAnimeId={linkedAnimeId}
            onPick={setSelectedAnimeId}
          />
          <Banner tone="info" title="고르면 통산 화수 기준으로 1화부터 붙인다">
            {PICK_NOTICE}
          </Banner>
        </div>
      </StepCard>
      <StepActions>
        <StepLink title={title} step={2} label="이전" />
        <StepLink title={title} step={4} label="다음 단계" isPrimary />
      </StepActions>
    </>
  )
}
