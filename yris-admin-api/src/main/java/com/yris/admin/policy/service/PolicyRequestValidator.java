package com.yris.admin.policy.service;

import com.yris.admin.policy.exception.PolicyException;
import java.util.List;

/**
 * 요청 값 판정 — 정책 슬러그 어휘와 본문 정리(SPEC §3.1).
 *
 * <p>슬러그를 경로에서 문자열로 받아 여기서 가른다. enum 으로 받으면 어휘 밖 값이 프레임워크의 변환 실패가 되는데, 그쪽도 {@code invalid-request}로
 * 덮이긴 하지만 어휘의 원천이 두 곳(enum·사용자 웹 스키마)으로 갈린다.
 */
public final class PolicyRequestValidator {

  /** 정책 슬러그 — 목록 순서이기도 하다. 사용자 웹과 같은 값(ARCH §5). */
  public static final List<String> SLUGS = List.of("privacy-policy", "terms");

  private PolicyRequestValidator() {}

  /**
   * @throws PolicyException 어휘 밖이면 400 {@code invalid-request}
   */
  public static String slug(String slug) {
    if (slug == null || !SLUGS.contains(slug)) {
      throw PolicyException.invalidRequest("unknown policy slug: " + slug);
    }
    return slug;
  }

  /**
   * 저장할 본문 — 빈 문자열만 null 로 바꾸고 공백뿐인 값은 그대로 둔다(SPEC §2 저장).
   *
   * <p>공백을 지우지 않는 것은 본문 서식이 사용자 페이지에 {@code whitespace-pre-line}으로 그대로 나가기 때문이다. 공백뿐인 본문도 시행할 수
   * 있다(케이스 25).
   */
  public static String body(String body) {
    return body == null || body.isEmpty() ? null : body;
  }
}
