package com.yris.cowatch.presence.repository;

import java.util.List;

/**
 * 후보 읽기 결과.
 *
 * @param roomAbsent 방 상태가 없는지
 * @param absentHostConnections 부재 방장의 연결 수
 * @param resolveToConnected 보류 해소 대상이 입장 순서에 있고 접속 중인지
 * @param candidates 입장 순서대로의 접속 중인 후보 전부(부재 방장·해소 대상 제외)
 */
public record CandidateRead(
    boolean roomAbsent,
    long absentHostConnections,
    boolean resolveToConnected,
    List<Candidate> candidates) {}
