package com.yris.core.seo.service;

import com.yris.core.guide.dto.interdomain.query.GuideViewQuery;
import com.yris.core.guide.dto.interdomain.result.EpisodeDisplayNumbersResult;
import com.yris.core.guide.dto.interdomain.result.GuideViewResult;
import com.yris.core.guide.exception.GuideNotFoundException;
import com.yris.core.guide.service.EpisodeListService;
import com.yris.core.guide.service.GuideService;
import com.yris.core.seo.dto.interdomain.query.GuidePageQuery;
import com.yris.core.seo.dto.interdomain.result.GuidePageResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * 가이드 페이지 첫 HTML — 첫 HTML만 읽는 검색·AI 수집기와 미리보기 로봇에게 그 회차 가이드 본문을 준다.
 *
 * <p>가이드 조회 API와 같은 조회를 익명으로 부른다. 로그인 사용자의 최근 본 가이드와 이용 사건은 남기지 않는다 — 앱이 뜨며 부르는 가이드 조회 API가 그 일을
 * 한다. 없는 회차는 가이드 조회와 같은 404다.
 *
 * <p>가이드를 먼저 읽고 틀을 나중에 읽는다. 없는 회차 요청이 틀 읽기를 일으키지 않게.
 *
 * <p>회차 이름은 표시 번호로 적는다(SPEC-FDH-371-api) — 회차 목록과 같은 조회에서 표를 받아 문서에 넘긴다. 주소는 시즌 안 번호 그대로다.
 */
@Service
public class GuidePageService {

  private final GuideService guideService;
  private final EpisodeListService episodeListService;
  private final WebPageTemplate template;
  private final ObjectMapper objectMapper;
  private final String webOrigin;

  /**
   * @param webOrigin 사용자 웹 오리진 — 대표 주소·언어판 주소의 앞부분이다. sitemap과 같은 설정을 읽는다
   */
  public GuidePageService(
      GuideService guideService,
      EpisodeListService episodeListService,
      WebPageTemplate template,
      ObjectMapper objectMapper,
      @Value("${yris.auth.oauth.web-base-url}") String webOrigin) {
    this.guideService = guideService;
    this.episodeListService = episodeListService;
    this.template = template;
    this.objectMapper = objectMapper;
    this.webOrigin = webOrigin;
  }

  /**
   * @throws GuideNotFoundException 없는 작품·회차이거나 가려진 회차
   * @throws IllegalStateException 앱 HTML 틀을 한 번도 읽지 못했을 때
   */
  public GuidePageResult render(GuidePageQuery query) {
    GuideViewResult guide =
        guideService.load(
            new GuideViewQuery(
                query.animeId(),
                query.season(),
                query.episode(),
                query.language().code(),
                null,
                null));
    EpisodeDisplayNumbersResult displayNumbers =
        episodeListService.loadDisplayNumbers(query.animeId(), query.language().code());
    String html =
        new GuidePageDocument(query, guide, displayNumbers, webOrigin, objectMapper)
            .render(template.html());
    return new GuidePageResult(html);
  }
}
