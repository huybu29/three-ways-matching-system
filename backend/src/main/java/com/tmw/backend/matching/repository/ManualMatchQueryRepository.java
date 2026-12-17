package com.tmw.backend.matching.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import com.tmw.backend.matching.entity.Match;

/**
 * Specification-capable query repository dedicated to BE-6 manual match listing (GET /api/matches)
 * so BE-5's MatchProposalRepository remains untouched.
 */
public interface ManualMatchQueryRepository
        extends JpaRepository<Match, UUID>, JpaSpecificationExecutor<Match> {
}

