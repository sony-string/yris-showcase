package com.yris.core.policy.service;

import com.yris.core.common.Language;
import com.yris.core.common.config.CacheConfig;
import com.yris.core.policy.dto.interdomain.result.PolicyDocumentResult;
import com.yris.core.policy.entity.PolicyDocument;
import com.yris.core.policy.entity.PolicyVersion;
import com.yris.core.policy.exception.PolicyNotFoundException;
import com.yris.core.policy.repository.PolicyDocumentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

/**
 * 정책 본문 보관 — 이미 정한 버전의 본문 조회 결과만 (정책, 버전, 언어) 키로 메모리에 둔다(ARCH-FDH-289 SD-8).
 *
 * <p>버전은 받기만 한다. 정하는 쪽은 {@link PolicyService}이고 요청마다 DB에서 정한다. 시행된 버전의 본문은 바뀌지 않으므로(SD-1) 키에 버전이 든
 * 보관분은 낡지 않고, core-api 태스크끼리 알릴 필요도 없다.
 *
 * <p>{@link PolicyService}와 빈을 가른 이유: 같은 빈 안 호출은 프록시를 타지 않아 {@code @Cacheable}이 걸리지 않는다.
 * {@code @Transactional}을 걸지 않은 것은 의도다 — 보관분 적중마다 트랜잭션을 열지 않는다.
 */
@Service
@RequiredArgsConstructor
public class PolicyDocumentReader {

  private final PolicyDocumentRepository policyDocumentRepository;

  /**
   * 정한 버전의 그 언어 본문을 준다. 키는 {@code <slug>:<version>:<LANG>}이다(예: {@code privacy-policy:2:KO}).
   *
   * <p>{@code version.getPolicy()}는 {@code findLatestPublishedBySlug}의 join fetch로 채워져 있어 트랜잭션 밖에서
   * 읽어도 안전하다. 본문이 없으면 예외로 끝나 보관하지 않는다 — 본문이 나중에 들어오면 다음 요청이 바로 읽는다.
   */
  @Cacheable(
      cacheNames = CacheConfig.POLICY_DOCUMENT_CACHE,
      key = "#version.policy.slug + ':' + #version.version + ':' + #language")
  public PolicyDocumentResult read(PolicyVersion version, Language language) {
    String slug = version.getPolicy().getSlug();
    PolicyDocument document =
        policyDocumentRepository
            .findByVersionAndLanguage(version.getId(), language)
            .orElseThrow(
                () ->
                    new PolicyNotFoundException(
                        "해당 언어의 정책 본문이 없습니다: slug=%s, lang=%s".formatted(slug, language.code())));

    return new PolicyDocumentResult(
        slug,
        version.getVersion(),
        version.getPublishedAt(),
        document.getLanguage(),
        document.getBody());
  }
}
