package com.yris.core.policy.controller.external;

import com.yris.core.common.Language;
import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.policy.dto.api.external.response.PolicyDocumentResponse;
import com.yris.core.policy.dto.interdomain.query.PolicyDocumentQuery;
import com.yris.core.policy.dto.interdomain.result.PolicyDocumentResult;
import com.yris.core.policy.service.PolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 정책 문서 조회 — 비인증 열람(US-7).
 *
 * <p>경로가 {@code /v1}인 것은 인증 쿠키를 발급·소비하지 않기 때문이다(D-36 판단 규칙).
 */
@RestController
@RequestMapping("/v1/policies")
@RequiredArgsConstructor
public class PolicyController {

  private final PolicyService policyService;

  @GetMapping("/{slug}")
  public PolicyDocumentResponse getPolicyDocument(
      @PathVariable String slug, @RequestParam(name = "lang") String lang) {
    // 쿼리 파라미터라 Bean Validation을 걸 Request DTO가 없다 — 형식 위반은 여기서 400으로 끊는다(SPEC §3).
    Language language =
        Language.from(lang)
            .orElseThrow(
                () ->
                    new InvalidRequestException("lang은 ko 또는 en이어야 합니다: lang=%s".formatted(lang)));

    PolicyDocumentResult result =
        policyService.findLatestDocument(new PolicyDocumentQuery(slug, language));
    return new PolicyDocumentResponse(
        result.slug(),
        result.version(),
        result.publishedAt(),
        result.language().code(),
        result.body());
  }
}
