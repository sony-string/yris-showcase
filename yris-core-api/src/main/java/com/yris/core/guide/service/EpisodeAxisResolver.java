package com.yris.core.guide.service;

import com.yris.core.guide.repository.GuideCatalogRepository;
import com.yris.core.guide.repository.GuideCatalogRepository.EpisodeAxisRow;
import com.yris.core.guide.repository.GuideCatalogRepository.EpisodePositionRow;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 회차 표현 변환의 <b>단일 격리 지점</b> — 튜플 ↔ 통산 N (ARCH-FDH-7 §6 LD-5 · decisions.md D-35).
 *
 * <p>URL·진행도의 (시즌, 시즌 내 회차) 튜플과 DynamoDB 게시본 키의 통산 N 사이 변환은 이 클래스에만 존재한다 — 표현이 흔들려도 교체 지점이 한 곳으로
 * 남는다. 변환의 원천은 계산이 아니라 <b>저장 컬럼</b>({@code episode.absolute_number})이다 — 시즌 화수 변경으로 같은 튜플의 통산값이 조용히
 * 달라지는 사고(C-1 계열)를 명시적 UPDATE 이벤트로 바꾼다.
 */
@Component
@RequiredArgsConstructor
public class EpisodeAxisResolver {

  private final GuideCatalogRepository catalogRepository;

  /** 튜플 → 회차 행(통산 N 포함). 축에 없으면 empty — 404 판정은 호출자 몫. */
  public Optional<EpisodeAxisRow> resolve(long animeId, int season, int episode, String lang) {
    return catalogRepository.findEpisode(animeId, season, episode, lang);
  }

  /** 통산 N → 튜플 좌표(+제목). 축 경계 밖이면 empty — prev/next null의 원천. */
  public Optional<EpisodePositionRow> toTuple(long animeId, int absoluteNumber, String lang) {
    return catalogRepository.findByAbsoluteNumber(animeId, absoluteNumber, lang);
  }
}
