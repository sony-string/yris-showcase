package com.yris.core.curation.service;

import com.yris.core.curation.dto.interdomain.query.MainBootstrapQuery;
import com.yris.core.curation.dto.interdomain.result.GuideSectionResult;
import com.yris.core.curation.dto.interdomain.result.MainBootstrapResult;
import com.yris.core.curation.dto.interdomain.result.RecentGuideResult;
import com.yris.core.curation.repository.CurationSectionRepository;
import com.yris.core.curation.repository.GuideSectionRow;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 메인 부트스트랩 조립 — 게시 섹션 메타 + 이어보기를 한 응답으로 내린다.
 *
 * <p>계약을 부트스트랩 1 + 섹션별 N으로 쪼갠 대가로 이 서비스는 <strong>카드를 전혀 읽지 않는다</strong>. 여기서 나가는 것은 메타뿐이고, 카드는 FE가
 * slug로 다시 부른다.
 *
 * <p><strong>격리 수준이 REPEATABLE READ인 이유</strong>: 한 응답에 담기는 두 조회가 같은 시점을 봐야 한다. 트랜잭션을 여는 것만으로는 격리
 * 수준이 올라가지 않고, 기본값(PostgreSQL READ COMMITTED)에서 스냅샷은 트랜잭션이 아니라 <em>문장</em> 단위로 잡혀 같은 트랜잭션 안의 두
 * SELECT가 서로 다른 시점을 본다. 대가는 사실상 없다 — 읽기 전용이라 직렬화 실패가 없고, 스냅샷을 조금 더 오래 잡지만 이 트랜잭션의 수명은 밀리초다.
 *
 * <p>OSIV는 꺼져 있다(규범: {@code yris-docs/context/backend/backend-module.md}) — 이 조회가 단일 프로젝션이라 지연 로딩이
 * 애초에 없다.
 */
@Service
@Transactional(
    transactionManager = "transactionManager",
    readOnly = true,
    isolation = Isolation.REPEATABLE_READ)
public class MainBootstrapService {

  private static final Logger LOG = LoggerFactory.getLogger(MainBootstrapService.class);

  private final CurationSectionRepository sectionRepository;
  private final MeterRegistry meterRegistry;

  public MainBootstrapService(
      CurationSectionRepository sectionRepository, MeterRegistry meterRegistry) {
    this.sectionRepository = sectionRepository;
    this.meterRegistry = meterRegistry;
  }

  /**
   * 부트스트랩 한 응답분을 조립한다.
   *
   * <p>섹션 메타 조회와 이어보기 조회를 <strong>한 트랜잭션·한 스냅샷</strong>에서 읽는다 — 둘이 갈리면 섹션은 있는데 이어보기만 다른 시점의 스냅샷이 되는
   * 상태가 응답 하나 안에 공존한다. 그 성질을 주는 것은 트랜잭션이 아니라 클래스에 명시한 격리 수준이다.
   */
  public MainBootstrapResult load(MainBootstrapQuery query) {
    return new MainBootstrapResult(
        resolvePublishedSections(query.lang()), loadRecentlyViewedGuides(query));
  }

  /**
   * 게시 섹션 메타를 요청 언어로 해소하고, 제목이 결손된 섹션을 걸러 낸다.
   *
   * <p><strong>제외와 관측을 함께 한다.</strong> 제외만 하면 섹션이 조용히 증발해 아무도 모르고, 관측만 하면 제목 없는 섹션이 그대로 내려가 FE Zod가
   * 본문 전체를 죽인다.
   *
   * <p>섹션은 <strong>제외</strong>하는데 작품 카드는 <strong>내리는</strong> 것이 갈리는 이유: 제목 없는 섹션을 내리면 본문 전체가 죽지만,
   * 제목 없는 카드가 죽이는 것은 그 섹션 하나다(격리 단위가 섹션이다). 게다가 카드 쪽은 제외하는 순간 {@code itemCount}와 실제 도착 카드 수가 어긋난다.
   *
   * <p>부제·추천 이유는 이 규칙의 대상이 <strong>아니다</strong>. nullable 계열이라 null이 정상 값이다.
   *
   * @see CurationI18nGateLeak 게이트 누수 관측 규약의 소유자
   * @see CurationSectionItemsService 카드 쪽의 갈린 처리
   */
  private List<GuideSectionResult> resolvePublishedSections(String lang) {
    List<GuideSectionResult> sections = new ArrayList<>();
    for (GuideSectionRow row : sectionRepository.findPublishedSectionMeta(lang)) {
      if (row.getTitle() == null) {
        reportI18nGateLeak(row, lang);
        continue;
      }
      sections.add(
          new GuideSectionResult(
              row.getSlug(),
              row.getTitle(),
              row.getSectionSubtitle(),
              row.getDisplayOrder(),
              row.getItemCount()));
    }
    return List.copyOf(sections);
  }

  /**
   * 누수 1건을 기록한다 — ERROR 로그(식별) + 카운터(추세).
   *
   * <p>이 관측점이 나르는 식별자는 {@code sectionId}이고, 그 값은 <strong>로그 본문에만</strong> 싣는다. 레벨·태그·로그 반출 규약과 그
   * 근거는 아래 소유자에 있다.
   *
   * @see CurationI18nGateLeak
   */
  private void reportI18nGateLeak(GuideSectionRow row, String lang) {
    LOG.error("게시 섹션의 제목 번역이 요청 언어에 없어 응답에서 제외했다. sectionId={} lang={}", row.getSectionId(), lang);
    CurationI18nGateLeak.increment(
        meterRegistry,
        CurationI18nGateLeak.REASON_SECTION_TITLE_MISSING,
        lang,
        "section_id",
        row.getSectionId());
  }

  /**
   * 이어보기 목록. 비로그인은 401이 아니라 빈 배열이다 — 이 엔드포인트가 optional 인증이기 때문이다.
   *
   * @see MainBootstrapResult 두 배열이 항상 존재해야 하는 이유
   */
  private List<RecentGuideResult> loadRecentlyViewedGuides(MainBootstrapQuery query) {
    if (!query.authenticated()) {
      return List.of();
    }
    // TODO: 최근 본 가이드 이력 테이블의 형태·보존기간이 미결이라 읽을 원천이 없다(FDH-28) ·
    // 회수조건: 이력 스키마가 develop에 도착하면 이력 ⋈ anime 최근순 조회로 이 자리를 채운다.
    // 위 비로그인 분기는 이 자리와 무관한 확정 계약이다 — 조회를 채워도 그대로 남는다.
    // 이 자리가 비어 있는 동안은 SELECT가 하나뿐이라 클래스의 REPEATABLE READ가 실효를 갖지 않는다.
    return List.of();
  }
}
