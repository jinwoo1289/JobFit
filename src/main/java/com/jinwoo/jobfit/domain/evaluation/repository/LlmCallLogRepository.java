package com.jinwoo.jobfit.domain.evaluation.repository;

import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LlmCallLogRepository extends JpaRepository<LlmCallLog, Long> {

    List<LlmCallLog> findByIdGreaterThanOrderByIdAsc(Long id);
}
