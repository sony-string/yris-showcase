package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.result.AnimeHeaderResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작품 헤더 조회 — 파이프라인 계약 뷰의 <strong>대표 행 하나</strong>를 읽는다.
 *
 * <p>등록·설정 관심사인 {@code AnimeService}와 섞지 않는다. 저쪽은 어드민 자기 DB와 서빙 DB에 쓰는 경로이고 이쪽은 남의 논리 DB를 읽기만 하는
 * 경로라, 한 클래스에 두면 트랜잭션 경계가 두 DB에 걸친다.
 *
 * <p>트랜잭션 매니저 이름을 명시한다 — 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외 없이</strong>
 * 성공한다. 그 생략은 {@code TransactionManagerNamingTest}가 빌드 시점에 막는다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class AnimeHeaderService {

  private final AnimeMetaViewRepository animeMetaViewRepository;

  public AnimeHeaderService(AnimeMetaViewRepository animeMetaViewRepository) {
    this.animeMetaViewRepository = animeMetaViewRepository;
  }

  /**
   * 그 작품의 헤더 재료.
   *
   * <p>조회는 <strong>대표 행 조건을 건 리포지토리 메서드</strong>를 그대로 쓴다. 뷰에는 회차 행에도 같은 작품 식별자가 실려 있어, 좁히지 않으면 1차
   * 캐시가 서로 다른 행을 한 식별자 아래로 합치고 제목 축이 회차 행 값으로 덮인다 — 예외는 나지 않고 결과만 조용히 틀어진다.
   *
   * <p>빈 값이 404의 유일한 근거다. <strong>등록만 되고 잡을 안 돌린 작품도 여기로 온다</strong> — 대표 행은 수집 산출물이라 아직 없다. 정상
   * 상태인데 헤더는 실패로 보이는 대가이고, 완화하지 않는다: 가리려면 소비자가 슬러그로 분기해야 하고 그러면 이 계약이 움직인다.
   *
   * @param animeId 작품 식별자
   * @throws AnimeException 그 식별자의 대표 행이 없으면 {@code anime-not-found}
   */
  public AnimeHeaderResult header(long animeId) {
    AnimeMetaView meta =
        animeMetaViewRepository
            .findByAnimeIdAndEpisodeOrdinalIsNull(animeId)
            .orElseThrow(() -> AnimeException.animeNotFound(animeId));
    return new AnimeHeaderResult(
        meta.getAnimeId(),
        meta.getTitleKo(),
        meta.getTitleNative(),
        meta.getTitleRomaji(),
        meta.getTitleEnglish());
  }
}
