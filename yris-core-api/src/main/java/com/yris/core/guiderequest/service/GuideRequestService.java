package com.yris.core.guiderequest.service;

import com.yris.core.anime.dto.interdomain.query.PublishedAnimeQuery;
import com.yris.core.anime.service.AnimeListService;
import com.yris.core.guiderequest.dto.interdomain.command.GuideRequestCommand;
import com.yris.core.guiderequest.dto.interdomain.command.HandOverGuideRequestsCommand;
import com.yris.core.guiderequest.dto.interdomain.command.MergeGuideRequestsCommand;
import com.yris.core.guiderequest.dto.interdomain.query.GuideRequestListQuery;
import com.yris.core.guiderequest.dto.interdomain.result.GuideRequestListResult;
import com.yris.core.guiderequest.exception.RequestableAnimeNotFoundException;
import com.yris.core.guiderequest.repository.GuideRequestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가이드 요청 넣기·취소·조회·옮기기.
 *
 * <p>넣기와 취소는 둘 다 멱등이다. 화면은 낙관적으로 버튼을 바꾸고 실패만 되돌리므로, 같은 요청이 두 번 와도(재시도·두 탭) 결과가 같아야 「다시 시도」가 안전하다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "transactionManager")
public class GuideRequestService {

  private final GuideRequestRepository guideRequestRepository;
  private final AnimeListService animeListService;

  /**
   * 요청을 넣는다 — 이미 있으면 아무것도 하지 않고 처음 요청 시각을 그대로 둔다.
   *
   * <p>공개 목록에 없는 작품은 거부한다. 목록에 없는 작품 카드는 화면에 그려지지 않으므로 그 번호로 오는 요청은 번호를 지어낸 것이고, 받아 두면 어드민 집계에 공개 전
   * 작품이 섞인다. 가이드 열람 가능 여부는 보지 않는다 — 가이드가 공개된 뒤에도 행을 남기는 설계라, 공개 직후 늦게 도착한 요청을 막을 이유가 없다.
   *
   * @throws RequestableAnimeNotFoundException 작품이 없거나 공개 목록에 나오지 않을 때
   */
  public void place(GuideRequestCommand command) {
    if (!animeListService.isPublished(new PublishedAnimeQuery(command.animeId()))) {
      throw new RequestableAnimeNotFoundException();
    }
    if (command.userId() != null) {
      guideRequestRepository.insertForMember(command.animeId(), command.userId());
    } else {
      guideRequestRepository.insertForVisitor(command.animeId(), command.visitorId());
    }
  }

  /** 요청을 취소한다 — 행 삭제이고, 없어도 성공이다. 작품 공개 여부를 묻지 않는다(비공개로 바뀐 작품의 요청도 취소할 수 있어야 한다). */
  public void withdraw(GuideRequestCommand command) {
    if (command.userId() != null) {
      guideRequestRepository.deleteForMember(command.animeId(), command.userId());
    } else {
      guideRequestRepository.deleteForVisitor(command.animeId(), command.visitorId());
    }
  }

  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public GuideRequestListResult find(GuideRequestListQuery query) {
    return new GuideRequestListResult(
        query.userId() != null
            ? guideRequestRepository.findAnimeIdsByUserId(query.userId())
            : guideRequestRepository.findAnimeIdsByVisitorId(query.visitorId()));
  }

  /**
   * 비회원 요청을 회원 요청으로 옮긴다 — 회원 가이드 요청마다 처리 전에 부른다.
   *
   * <p>두 단계가 한 트랜잭션이다. 중복 삭제만 커밋되고 옮기기가 실패하면 비회원 요청이 사라진 채로 남는다 — 실패하면 둘 다 되돌아가고 다음 회원 요청이 다시 옮긴다.
   * 옮길 행이 없어도 성공이다.
   */
  public void merge(MergeGuideRequestsCommand command) {
    guideRequestRepository.deleteVisitorDuplicatesOfMember(command.visitorId(), command.userId());
    guideRequestRepository.reassignVisitorToMember(command.visitorId(), command.userId());
  }

  /**
   * 한 브라우저의 예전 방문자 번호 요청을 지금 번호로 넘긴다 — 비회원 가이드 요청마다 처리 전에 부른다. 두 단계가 한 트랜잭션이고 넘길 행이 없어도 성공이다({@link
   * #merge}와 같은 규칙).
   */
  public void handOver(HandOverGuideRequestsCommand command) {
    guideRequestRepository.deleteVisitorDuplicatesOfVisitor(
        command.fromVisitorId(), command.toVisitorId());
    guideRequestRepository.reassignVisitorToVisitor(command.fromVisitorId(), command.toVisitorId());
  }
}
