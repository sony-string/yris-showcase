package com.yris.admin.anime.service;

import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 외부 작품 식별자가 이미 쓰이고 있는지 — <strong>판정이 사는 단 한 곳</strong>.
 *
 * <p>같은 규칙을 두 경로가 쓴다(ARCH §6 D-3): 후보 조회는 고르는 순간 겹침을 <em>보여 주고</em>, 저장은 그 겹침을 <em>막는다</em>. 규칙을 두
 * 벌로 두면 화면이 «괜찮다»고 그린 후보가 저장에서 막히거나 그 반대가 되고, 어느 쪽이 참인지 사람이 알 수 없다. 그래서 컴포넌트를 하나 두고 두 경로가 그것을 부른다.
 *
 * <p><strong>모수를 한 번에 떠서 스냅숏으로 넘긴다.</strong> 후보 조회는 식별자 수십 개를 연달아 물으므로 물음마다 뷰를 읽으면 왕복이 그만큼 는다. 스냅숏의
 * 대가는 «그 사이에 남이 등록하면 못 본다»인데, 저장 시점에 다시 판정하므로 그 창이 실제 오등록으로 이어지지 않는다.
 *
 * <p>모수는 <strong>철회되지 않은</strong> 등록 설정뿐이다 — 오등록을 지우고 같은 식별자로 다시 올리는 것이 이 스토리의 주 시나리오이고, 철회분을 세면 그
 * 경로가 잠긴다.
 */
@Service
public class ExternalIdConflictFinder {

  private final OnboardingContractGateway onboardingContractGateway;
  private final ObjectMapper objectMapper;

  public ExternalIdConflictFinder(
      OnboardingContractGateway onboardingContractGateway, ObjectMapper objectMapper) {
    this.onboardingContractGateway = onboardingContractGateway;
    this.objectMapper = objectMapper;
  }

  /**
   * 지금 쓰이고 있는 외부 식별자 전량을 떠 온다.
   *
   * @param selfAnimeId 갱신 대상 작품이면 그 식별자 — 모수에서 뺀다(자기 식별자를 자기와 겹친다고 판정하지 않는다). 등록·조회면 {@code null}
   */
  public Snapshot snapshot(Long selfAnimeId) {
    Map<Integer, Long> anilistOwners = new HashMap<>();
    Map<Long, Long> tmdbOwners = new HashMap<>();

    for (OnboardingRegistrationView registration :
        onboardingContractGateway.findActiveRegistrations()) {
      Long animeId = registration.getAnimeId();
      if (selfAnimeId != null && selfAnimeId.equals(animeId)) {
        continue;
      }
      for (Integer mediaId : anilistMediaIdsOf(registration)) {
        anilistOwners.putIfAbsent(mediaId, animeId);
      }
      if (registration.getTmdbSeriesId() != null) {
        tmdbOwners.putIfAbsent(registration.getTmdbSeriesId(), animeId);
      }
    }
    return new Snapshot(Map.copyOf(anilistOwners), Map.copyOf(tmdbOwners));
  }

  /**
   * 뷰가 나르는 {@code [{"season": n, "media_id": n}, …]} 원문을 미디어 식별자 집합으로 푼다.
   *
   * <p>깨진 JSON을 <strong>빈 집합으로 접지 않는다</strong>. 접으면 중복 검사가 조용히 헐거워져, 같은 작품이 두 번 등록되고도 아무 신호가 남지
   * 않는다.
   */
  private List<Integer> anilistMediaIdsOf(OnboardingRegistrationView registration) {
    String raw = registration.getAnilistMediaIds();
    if (raw == null || raw.isBlank()) {
      return List.of();
    }
    try {
      List<Integer> mediaIds = new ArrayList<>();
      for (JsonNode entry : objectMapper.readTree(raw)) {
        JsonNode mediaId = entry.get("media_id");
        if (mediaId != null && mediaId.isInt()) {
          mediaIds.add(mediaId.intValue());
        }
      }
      return mediaIds;
    } catch (JacksonException exception) {
      throw new IllegalStateException(
          "등록 설정 뷰의 anilist_media_ids를 읽지 못했다 — animeId=%d".formatted(registration.getAnimeId()),
          exception);
    }
  }

  /**
   * 한 시점의 외부 식별자 소유 지도.
   *
   * <p>AniList는 <strong>집합끼리</strong> 겹치는지로 판정한다 — 한 작품이 시즌마다 다른 미디어를 갖기 때문에 원소 하나만 겹쳐도 같은 작품을 두 번
   * 올리는 것이다(PRD FR-4). 그 «집합 대 집합»이 여기서는 «원소별 조회»로 표현된다: 물어보는 쪽이 자기 집합의 원소를 하나씩 대면 곧 교집합 판정이다.
   */
  public record Snapshot(Map<Integer, Long> anilistOwners, Map<Long, Long> tmdbOwners) {

    public Optional<Long> animeUsingAnilistMediaId(int mediaId) {
      return Optional.ofNullable(anilistOwners.get(mediaId));
    }

    public Optional<Long> animeUsingTmdbSeriesId(long tmdbSeriesId) {
      return Optional.ofNullable(tmdbOwners.get(tmdbSeriesId));
    }
  }
}
