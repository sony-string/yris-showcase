package com.yris.admin.publish.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.core.repository.GuidePublicationRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 블록 게시가 끝난 뒤 그 게시로 바뀐 (통산 회차, 언어)마다 게시 시각을 남긴다 — 사용자 웹 sitemap이 이 시각을 그 가이드 주소의 수정일로 쓴다.
 *
 * <p>게시본 저장소 쓰기·계약 마킹과 다른 DB라 별도 트랜잭션이다. 게시본이 이미 올라간 뒤에 쓰므로 이 쓰기가 실패해도 사용자가 보는 가이드는 맞고, sitemap
 * 수정일만 앞 게시 시각(없으면 sitemap의 내용 기준일)에 머문다.
 */
@Component
class GuidePublicationWriter {

  private final GuidePublicationRepository guidePublicationRepository;

  GuidePublicationWriter(GuidePublicationRepository guidePublicationRepository) {
    this.guidePublicationRepository = guidePublicationRepository;
  }

  /** 올라간 뷰들의 (통산 회차, 언어)를 한 번씩만 덮어쓴다 — 한 경계에 블록이 여럿이라도 행은 언어마다 하나다. */
  @Transactional("coreTransactionManager")
  void record(long animeId, Collection<ViewKey> published, Instant publishedAt) {
    Set<BoundaryLanguage> targets = new LinkedHashSet<>();
    for (ViewKey viewKey : published) {
      targets.add(new BoundaryLanguage(viewKey.boundaryN(), viewKey.lang()));
    }
    for (BoundaryLanguage target : targets) {
      guidePublicationRepository.upsert(animeId, target.boundaryN(), target.lang(), publishedAt);
    }
  }

  private record BoundaryLanguage(int boundaryN, String lang) {}
}
