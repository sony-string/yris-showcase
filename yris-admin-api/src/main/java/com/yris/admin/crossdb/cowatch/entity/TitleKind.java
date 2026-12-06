package com.yris.admin.crossdb.cowatch.entity;

/**
 * 같이보기 작품 종류 — TMDB TV 작품이냐 영화냐(SD-32).
 *
 * <p>TMDB는 TV와 영화에 번호를 따로 매겨 같은 번호가 둘 다 있다(12429는 영화 「벼랑 위의 포뇨」이자 TV 「Téléfrançais!」). 그래서 작품은 (종류,
 * TMDB 번호)로 구분한다. 영화는 시즌 1·1화인 회차 하나로 담는다. 이 값은 어드민 안에서만 쓰고 같이보기 조회에는 나가지 않는다.
 */
public enum TitleKind {
  TV,
  MOVIE
}
