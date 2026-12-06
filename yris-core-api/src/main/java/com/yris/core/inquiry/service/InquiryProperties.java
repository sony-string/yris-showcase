package com.yris.core.inquiry.service;

import java.util.Map;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 문의 운영 설정 — 알림 보낼 곳, 어드민 링크의 오리진, 파기 시각.
 *
 * <p>채널 매핑을 DB가 아니라 설정에 두는 것은 값이 시크릿이기 때문이다. 웹훅 URL 은 그 자체가 발송 권한이라 행으로 두면 DB 백업·조회 경로마다 권한이 복사된다.
 *
 * @param adminWebBaseUrl 알림 버튼이 가리키는 어드민 오리진
 */
@ConfigurationProperties(prefix = "yris.inquiry")
public record InquiryProperties(Slack slack, String adminWebBaseUrl, Purge purge) {

  /** 설정이 통째로 비어도 부팅은 되어야 한다 — 알림만 건너뛰고 접수는 돈다. */
  public InquiryProperties {
    slack = slack == null ? new Slack(Map.of()) : slack;
  }

  /**
   * 카테고리별 웹훅.
   *
   * @param webhookUrls 키는 카테고리 slug 이고 {@code default} 는 매핑이 없을 때의 기본 채널이다
   */
  public record Slack(Map<String, String> webhookUrls) {

    private static final String DEFAULT_KEY = "default";

    /**
     * 그 카테고리가 갈 채널 — 매핑이 없으면 기본 채널이다.
     *
     * <p>빈 값을 값 없음과 같게 보는 이유: 배포 환경은 키를 지우지 않고 빈 문자열로 둔다(환경 변수 기본값). 빈 문자열을 URL 로 취급하면 발송이 매번 실패
     * 로그를 남긴다.
     */
    public Optional<String> webhookFor(String categorySlug) {
      return urlAt(categorySlug).or(() -> urlAt(DEFAULT_KEY));
    }

    private Optional<String> urlAt(String key) {
      if (webhookUrls == null) {
        return Optional.empty();
      }
      return Optional.ofNullable(webhookUrls.get(key)).filter(url -> !url.isBlank());
    }
  }

  /**
   * 파기 잡 일정.
   *
   * @param cron 실행 시각. 시간대는 잡이 {@code Asia/Seoul} 로 고정한다
   */
  public record Purge(String cron) {}
}
