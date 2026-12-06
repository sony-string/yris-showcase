package com.yris.core.animelike.service;

import com.yris.core.anime.dto.interdomain.query.PublishedAnimeQuery;
import com.yris.core.anime.service.AnimeListService;
import com.yris.core.animelike.dto.interdomain.command.AnimeLikeCommand;
import com.yris.core.animelike.dto.interdomain.query.AnimeLikeQuery;
import com.yris.core.animelike.exception.LikeableAnimeNotFoundException;
import com.yris.core.animelike.repository.AnimeLikeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작품 좋아요 넣기·취소·조회 (SPEC-FDH-401 §5).
 *
 * <p>넣기와 취소는 둘 다 멱등이다 — 화면이 낙관적으로 버튼을 바꾸고 실패만 되돌리므로 같은 요청이 두 번 와도 결과가 같아야 한다.
 *
 * <p>비회원 좋아요를 계정으로 옮기지 않는다(SD-5) — 가이드 요청의 옮기기·넘겨받기를 따라 하지 않는다. 좋아요 수는 화면에 내보내지 않으므로 옮겨 합칠 이유가 없다.
 *
 * <p>세 연산 모두 작품이 공개 목록에 나오지 않으면 404 다. 목록에 없는 작품의 가이드 화면은 열리지 않으므로 그 번호로 오는 요청은 번호를 지어낸 것이다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "transactionManager")
public class AnimeLikeService {

  private final AnimeLikeRepository animeLikeRepository;
  private final AnimeListService animeListService;

  /**
   * @throws LikeableAnimeNotFoundException 작품이 없거나 공개 목록에 나오지 않을 때
   */
  public void like(AnimeLikeCommand command) {
    requireListed(command.animeId());
    if (command.userId() != null) {
      animeLikeRepository.insertForMember(command.animeId(), command.userId());
    } else {
      animeLikeRepository.insertForVisitor(command.animeId(), command.visitorId());
    }
  }

  /** 줄 삭제이고 없어도 성공이다. @throws LikeableAnimeNotFoundException 작품이 없거나 공개 목록에 나오지 않을 때 */
  public void unlike(AnimeLikeCommand command) {
    requireListed(command.animeId());
    if (command.userId() != null) {
      animeLikeRepository.deleteForMember(command.animeId(), command.userId());
    } else {
      animeLikeRepository.deleteForVisitor(command.animeId(), command.visitorId());
    }
  }

  /**
   * @throws LikeableAnimeNotFoundException 작품이 없거나 공개 목록에 나오지 않을 때
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public boolean isLiked(AnimeLikeQuery query) {
    requireListed(query.animeId());
    return query.userId() != null
        ? animeLikeRepository.existsByAnimeIdAndUserId(query.animeId(), query.userId())
        : animeLikeRepository.existsByAnimeIdAndVisitorId(query.animeId(), query.visitorId());
  }

  private void requireListed(long animeId) {
    if (!animeListService.isPublished(new PublishedAnimeQuery(animeId))) {
      throw new LikeableAnimeNotFoundException();
    }
  }
}
