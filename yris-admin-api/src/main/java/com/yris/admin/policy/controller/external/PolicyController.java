package com.yris.admin.policy.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.policy.dto.api.external.request.PolicyBodyRequest;
import com.yris.admin.policy.dto.api.external.response.PolicyListResponse;
import com.yris.admin.policy.dto.api.external.response.PolicyVersionResponse;
import com.yris.admin.policy.dto.interdomain.command.CreatePolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.command.DeletePolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.command.PublishPolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.command.SavePolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.query.PolicyVersionQuery;
import com.yris.admin.policy.dto.interdomain.result.PolicyListResult;
import com.yris.admin.policy.dto.interdomain.result.PolicyVersionResult;
import com.yris.admin.policy.service.PolicyService;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 약관·처리방침 버전 관리 표면 — 경로 6개(ARCH §5). 전부 어드민 세션이 필요하고 성공은 모두 200이다.
 *
 * <p>{@code slug}는 문자열로 받아 service 가 어휘를 가른다({@code invalid-request}). {@code version}은
 * {@code @Positive int}다 — 양의 정수가 아니면 400 {@code invalid-request}(Spring 4xx 를 덮는 기존 처리). 행위자는 본문이
 * 아니라 세션에서 온다.
 */
@RestController
@RequestMapping("/v1/policies")
public class PolicyController {

  private final PolicyService policyService;

  public PolicyController(PolicyService policyService) {
    this.policyService = policyService;
  }

  /** 두 정책의 버전 목록 — 번호 내림차순, 작성 중 포함. */
  @GetMapping
  public PolicyListResponse list() {
    PolicyListResult result = policyService.list();
    return new PolicyListResponse(
        result.policies().stream()
            .map(
                policy ->
                    new PolicyListResponse.PolicyItem(
                        policy.slug(),
                        policy.versions().stream()
                            .map(
                                row ->
                                    new PolicyListResponse.VersionItem(
                                        row.version(),
                                        row.status(),
                                        row.publishedAt(),
                                        row.publishedBy(),
                                        row.lastSavedBy(),
                                        row.lastSavedAt()))
                            .toList()))
            .toList());
  }

  /** 버전 하나 — 한·영 본문, 상태, 기록. */
  @GetMapping("/{slug}/versions/{version}")
  public PolicyVersionResponse version(
      @PathVariable String slug, @PathVariable @Positive int version) {
    return toResponse(policyService.version(new PolicyVersionQuery(slug, version)));
  }

  /** 작성 중 만들기 — 번호는 서버가 정한다. 두 번째는 409. */
  @PostMapping("/{slug}/versions")
  public PolicyVersionResponse create(
      @PathVariable String slug, @AuthenticatedAdmin String actorName) {
    return toResponse(policyService.create(new CreatePolicyVersionCommand(slug, actorName)));
  }

  /** 작성 중 한·영 본문 저장 — 전체 교체, 멱등. */
  @PutMapping("/{slug}/versions/{version}")
  public PolicyVersionResponse save(
      @PathVariable String slug,
      @PathVariable @Positive int version,
      @RequestBody PolicyBodyRequest request,
      @AuthenticatedAdmin String actorName) {
    return toResponse(
        policyService.save(
            new SavePolicyVersionCommand(
                slug, version, request.bodyKo(), request.bodyEn(), actorName)));
  }

  /** 작성 중 삭제 — 200 빈 본문. 두 번째는 404. */
  @DeleteMapping("/{slug}/versions/{version}")
  public void delete(@PathVariable String slug, @PathVariable @Positive int version) {
    policyService.delete(new DeletePolicyVersionCommand(slug, version));
  }

  /** 지금 시행 — 다시 눌러도 안전하다(LD-2). */
  @PostMapping("/{slug}/versions/{version}/publish")
  public PolicyVersionResponse publish(
      @PathVariable String slug,
      @PathVariable @Positive int version,
      @AuthenticatedAdmin String actorName) {
    return toResponse(
        policyService.publish(new PublishPolicyVersionCommand(slug, version, actorName)));
  }

  private static PolicyVersionResponse toResponse(PolicyVersionResult result) {
    return new PolicyVersionResponse(
        result.slug(),
        result.version(),
        result.status(),
        result.publishedAt(),
        result.bodyKo(),
        result.bodyEn(),
        result.history().stream()
            .map(
                item ->
                    new PolicyVersionResponse.HistoryItem(
                        item.action(), item.actorName(), item.at()))
            .toList());
  }
}
