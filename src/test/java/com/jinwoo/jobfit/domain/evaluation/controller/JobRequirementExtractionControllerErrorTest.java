package com.jinwoo.jobfit.domain.evaluation.controller;

import com.jinwoo.jobfit.domain.evaluation.exception.LlmTimeoutException;
import com.jinwoo.jobfit.domain.evaluation.service.JobRequirementExtractionService;
import com.jinwoo.jobfit.global.exception.GlobalExceptionHandler;
import com.jinwoo.jobfit.global.policy.EditPolicy;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 재추출 중 타임아웃이 나도 LlmResponseException 핸들러를 타 502로 응답하는지 확인한다.
 * LlmTimeoutException 전용 핸들러는 없고, 504 매핑은 즉석 평가 PR에서 다시 판단하기로 했다.
 */
class JobRequirementExtractionControllerErrorTest {

    @Test
    void reExtract_llmTimeout_respondsBadGateway() throws Exception {
        JobRequirementExtractionService service = Mockito.mock(JobRequirementExtractionService.class);
        Mockito.when(service.reExtract(1L))
                .thenThrow(new LlmTimeoutException("OpenAI 호출 시간을 초과했습니다(connect/read 타임아웃)", null));
        MockMvc mockMvc = MockMvcBuilders
                .standaloneSetup(new JobRequirementExtractionController(service, new EditPolicy(true)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(post("/api/jobs/1/re-extract"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502));
    }
}
