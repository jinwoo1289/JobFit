package com.jinwoo.jobfit.domain.evaluation.entity;

import com.jinwoo.jobfit.domain.evaluation.client.LlmUsage;
import com.jinwoo.jobfit.domain.evaluation.vo.LlmCallTag;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * LLM 호출 1번 = 1행. 평가 1회당 호출 수·토큰·소요 시간 기준선을 내려고 남긴다.
 * 숫자와 분류값만 저장한다. 프롬프트·응답 본문, 예외 메시지, IP·프로필 등 사용자 정보는 저장하지 않는다.
 */
@Entity
@Table(
        name = "llm_call_logs",
        indexes = {
                @Index(name = "idx_llm_call_logs_request_id", columnList = "request_id"),
                @Index(name = "idx_llm_call_logs_job_posting_id", columnList = "job_posting_id")
        }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LlmCallLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // HTTP 요청 단위(RequestIdFilter) 또는 eval 실행 회차("eval-<실행 시각>"). 둘 다 아니면 null.
    @Column(name = "request_id", length = 64)
    private String requestId;

    // 태그 없이 호출되면 null(호출 지점이 태그를 넘기지 않은 경우).
    @Enumerated(EnumType.STRING)
    @Column(name = "call_type", length = 20)
    private LlmCallType callType;

    @Column(name = "model", nullable = false, length = 50)
    private String model;

    @Column(name = "prompt_version")
    private Integer promptVersion;

    // 저장하지 않는 임시 공고(즉석 평가)면 null.
    @Column(name = "job_posting_id")
    private Long jobPostingId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private LlmCallStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "error_type", length = 20)
    private LlmCallErrorType errorType;

    // 실패한 호출이나 응답에 usage가 없으면 null.
    @Column(name = "prompt_tokens")
    private Integer promptTokens;

    @Column(name = "completion_tokens")
    private Integer completionTokens;

    @Column(name = "cached_tokens")
    private Integer cachedTokens;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    private LlmCallLog(String requestId, LlmCallTag tag, String model, LlmCallStatus status, LlmCallErrorType errorType,
                       LlmUsage usage, long durationMs, LocalDateTime createdAt) {
        this.requestId = requestId;
        this.callType = tag == null ? null : tag.callType();
        this.promptVersion = tag == null ? null : tag.promptVersion();
        this.jobPostingId = tag == null ? null : tag.jobPostingId();
        this.model = model;
        this.status = status;
        this.errorType = errorType;
        this.promptTokens = usage.promptTokens();
        this.completionTokens = usage.completionTokens();
        this.cachedTokens = usage.cachedTokens();
        this.durationMs = durationMs;
        this.createdAt = createdAt;
    }

    public static LlmCallLog success(String requestId, LlmCallTag tag, String model, LlmUsage usage,
                                     long durationMs, LocalDateTime createdAt) {
        return new LlmCallLog(requestId, tag, model, LlmCallStatus.SUCCESS, null,
                usage == null ? LlmUsage.unknown() : usage, durationMs, createdAt);
    }

    public static LlmCallLog failure(String requestId, LlmCallTag tag, String model, LlmCallErrorType errorType,
                                     long durationMs, LocalDateTime createdAt) {
        return new LlmCallLog(requestId, tag, model, LlmCallStatus.FAILURE, errorType,
                LlmUsage.unknown(), durationMs, createdAt);
    }
}
